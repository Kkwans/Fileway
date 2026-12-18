param(
    [ValidateSet('Debug', 'Release')][string] $Configuration = 'Debug',
    [string] $ToolsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-tools')),
    [string] $ArtifactsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-artifacts\local')),
    [string] $NuGetPackagesRoot,
    [string] $MediaRuntimeRoot,
    [switch] $Publish
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Use-WindowsEnvironment.ps1') -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
$windowsRoot = Split-Path -Parent $PSScriptRoot
& (Join-Path $PSScriptRoot 'Restore-CodePreview.ps1') -ArtifactsRoot $env:FilewayArtifactsRoot
& (Join-Path $PSScriptRoot 'Build-GoHost.ps1') -Configuration $Configuration -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
& (Join-Path $PSScriptRoot 'Build-GoServer.ps1') -Configuration $Configuration -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
. (Join-Path $PSScriptRoot 'EditorPayload.ps1')
$editorSource = Join-Path $windowsRoot 'editor'
$editorWork = Join-Path $env:FilewayArtifactsRoot 'markdown-editor-work'
$editorWorkItem = Get-Item -LiteralPath $editorWork -Force -ErrorAction SilentlyContinue
if ($editorWorkItem -and (-not $editorWorkItem.PSIsContainer -or ($editorWorkItem.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
    throw 'Markdown editor work area must be an ordinary directory.'
}
New-Item -ItemType Directory -Path $editorWork -Force | Out-Null
foreach ($name in Get-MarkdownEditorInputs) {
    Copy-Item -LiteralPath (Join-Path $editorSource $name) -Destination $editorWork -Force
}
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
    if (-not (Test-Path -LiteralPath (Join-Path $MediaRuntimeRoot 'libmpv-2.dll'))) { throw 'Preview publishing requires the pinned native media runtime. See vendor/mpv.' }
    & dotnet publish $project -c $Configuration -p:Platform=x64 $mediaProperty --no-build --nologo
    if ($LASTEXITCODE -ne 0) { throw 'Windows publish failed.' }
}
