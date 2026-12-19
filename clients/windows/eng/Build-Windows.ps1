param(
    [ValidateSet('Debug', 'Release')][string] $Configuration = 'Debug',
    [string] $ToolsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-tools')),
    [string] $ArtifactsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-artifacts\local')),
    [string] $NuGetPackagesRoot,
    [string] $MediaRuntimeRoot,
    [switch] $Publish
)
$ErrorActionPreference = 'Stop'
if ($Publish) {
    # Fail before setting up writable build directories or restoring dependencies.
    . (Join-Path $PSScriptRoot 'Test-LockedMediaPayload.ps1')
    $mediaLock = Join-Path $PSScriptRoot '..\vendor\mpv\runtime-packages.lock.json'
    try {
        if (-not $MediaRuntimeRoot) {
            $MediaRuntimeRoot = [IO.Path]::Combine([IO.Path]::GetFullPath($ArtifactsRoot), 'media-runtime', 'x64')
        }
        $MediaRuntimeRoot = [IO.Path]::GetFullPath($MediaRuntimeRoot)
        Assert-LockedMediaBuildInput -MediaRoot $MediaRuntimeRoot -LockPath $mediaLock
    } catch {
        throw "Windows publish media preflight failed: $($_.Exception.Message) Use the pinned runtime in vendor/mpv/README.md."
    }
}
. (Join-Path $PSScriptRoot 'Use-WindowsEnvironment.ps1') -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
$windowsRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'Restore-CodePreview.ps1') -ArtifactsRoot $env:FilewayArtifactsRoot
& (Join-Path $PSScriptRoot 'Build-GoHost.ps1') -Configuration $Configuration -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
& (Join-Path $PSScriptRoot 'Build-GoServer.ps1') -Configuration $Configuration -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
. (Join-Path $PSScriptRoot 'EditorPayload.ps1')
$editorSource = Join-Path $windowsRoot 'editor'
$editorWork = Join-Path $env:FilewayArtifactsRoot 'markdown-editor-work'
Copy-MarkdownEditorInputs -EditorSource $editorSource -WorkDirectory $editorWork
$editorPackageManager = (Get-Content -LiteralPath (Join-Path $editorSource 'package.json') -Raw | ConvertFrom-Json).packageManager
& corepack $editorPackageManager --dir $editorWork install --frozen-lockfile
if ($LASTEXITCODE -ne 0) { throw 'Markdown editor dependencies could not be restored.' }
$editorInputDigest = Get-MarkdownEditorInputDigest $editorWork
$editorDist = Join-Path $editorWork 'dist'
if (Get-Item -LiteralPath $editorDist -Force -ErrorAction SilentlyContinue) { Assert-MarkdownOutputDirectory $editorDist }
& corepack $editorPackageManager --dir $editorWork exec vite build --emptyOutDir
if ($LASTEXITCODE -ne 0) { throw 'Markdown editor bundle failed.' }
if ((Get-MarkdownEditorInputDigest $editorWork) -cne $editorInputDigest) { throw 'Markdown editor inputs changed during the build.' }
Write-MarkdownEditorSnapshot -Dist $editorDist -InputDigest $editorInputDigest
$project = Join-Path $windowsRoot 'src\Fileway.App\Fileway.App.csproj'
if (-not $MediaRuntimeRoot) { $MediaRuntimeRoot = Join-Path $env:FilewayArtifactsRoot 'media-runtime\x64' }
$mediaProperty = "-p:FilewayMediaRuntimeRoot=$([System.IO.Path]::GetFullPath($MediaRuntimeRoot))"
$buildLog = Join-Path $env:FilewayArtifactsRoot "winui-$Configuration.binlog"
& dotnet build $project -c $Configuration -p:Platform=x64 $mediaProperty --nologo "-bl:$buildLog"
if ($LASTEXITCODE -ne 0) { throw 'Windows build failed. See the external binlog.' }
if ($Publish) {
    # Preserve the late presence check if the runtime changes during the build.
    if (-not (Test-Path -LiteralPath (Join-Path $MediaRuntimeRoot 'libmpv-2.dll'))) { throw 'Preview publishing requires the pinned native media runtime. See vendor/mpv.' }
    & dotnet publish $project -c $Configuration -p:Platform=x64 $mediaProperty --no-build --nologo
    if ($LASTEXITCODE -ne 0) { throw 'Windows publish failed.' }
}
