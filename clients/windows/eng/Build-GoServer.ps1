param(
    [ValidateSet('Debug', 'Release')][string] $Configuration = 'Debug',
    [string] $ServerVersion,
    [switch] $SkipWebBuild,
    [string] $ToolsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-tools')),
    [string] $ArtifactsRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..\..\..\Fileway-windows-artifacts\local')),
    [string] $NuGetPackagesRoot
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Use-WindowsEnvironment.ps1') -ToolsRoot $ToolsRoot -ArtifactsRoot $ArtifactsRoot -NuGetPackagesRoot $NuGetPackagesRoot
$windowsRoot = Split-Path -Parent $PSScriptRoot
$repositoryRoot = [System.IO.Path]::GetFullPath((Join-Path $windowsRoot '..\..'))
if (-not $ServerVersion) {
    $projectText = Get-Content -LiteralPath (Join-Path $windowsRoot 'src\Fileway.App\Fileway.App.csproj') -Raw
    $match = [regex]::Match($projectText, '<Version>([^<]+)</Version>')
    if (-not $match.Success) { throw 'Cannot resolve the bundled server version from the client project.' }
    $ServerVersion = $match.Groups[1].Value
}
$commit = (& git -C $repositoryRoot rev-parse --verify HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or $commit -notmatch '^[0-9a-f]{40}$') { throw 'Cannot resolve the source commit.' }

# The bundled server must serve the product Web UI, so the same embedded asset tree CI downloads is built here.
$webSource = Join-Path $repositoryRoot 'server\frontend'
$embedded = Join-Path $repositoryRoot 'server\backend\frontend\dist'
if (-not $SkipWebBuild) {
    $corepack = Get-Command corepack -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $corepack) { throw 'Corepack is required to restore and build the bundled Web UI.' }
    $packageManager = (Get-Content -LiteralPath (Join-Path $webSource 'package.json') -Raw | ConvertFrom-Json).packageManager
    if ($packageManager -isnot [string] -or $packageManager -cnotmatch '^pnpm@[0-9]+\.[0-9]+\.[0-9]+(?:\+sha512\.[0-9a-f]{128})?\z') {
        throw 'The bundled Web UI manifest does not pin pnpm to a concrete version.'
    }
    Push-Location -LiteralPath $webSource
    try {
        # The directory may be stale or partial. Only a successful frozen restore may unlock the build.
        & $corepack.Source $packageManager install --frozen-lockfile --verify-store-integrity
        if ($LASTEXITCODE -ne 0) { throw 'Could not restore locked Web dependencies. Check access to the package registry or the local cache.' }
        & $corepack.Source $packageManager exec vite build
        if ($LASTEXITCODE -ne 0) { throw 'Web UI build failed.' }
    }
    finally { Pop-Location }
    & node (Join-Path $repositoryRoot 'server\scripts\embed-web.mjs')
    if ($LASTEXITCODE -ne 0) { throw 'Embedding the Web UI into the server source tree failed.' }
}
# The Go root handler serves public/index.html; a root-level index is not that entry.
$public = Join-Path $embedded 'public'
$index = Join-Path $public 'index.html'
foreach ($directory in $embedded, $public) {
    $entry = Get-Item -LiteralPath $directory -Force -ErrorAction SilentlyContinue
    if (-not $entry -or -not $entry.PSIsContainer -or ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'The server would ship without a Web UI: the embedded dist and public directories must exist without reparse points.'
    }
}
$entry = Get-Item -LiteralPath $index -Force -ErrorAction SilentlyContinue
if (-not $entry -or $entry.PSIsContainer -or ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $entry.Length -le 0) {
    throw 'The server would ship without a Web UI: server/backend/frontend/dist/public/index.html must be a nonempty ordinary file. Rebuild or embed the reviewed Web build first.'
}
$webFiles = @(Get-ChildItem -LiteralPath $embedded -Recurse -File)
$webBytes = ($webFiles | Measure-Object -Property Length -Sum).Sum

$outputDirectory = Join-Path $env:FilewayArtifactsRoot "server\$Configuration"
New-Item -ItemType Directory -Path $outputDirectory -Force | Out-Null
$executable = Join-Path $outputDirectory 'fileway-server.exe'
$backend = [System.IO.Path]::GetFullPath((Join-Path $repositoryRoot 'server\backend'))
$versionPackage = 'github.com/Kkwans/nas-file-browser/backend/version'
$previousCgo = $env:CGO_ENABLED
try {
    $env:CGO_ENABLED = '0'
    Push-Location -LiteralPath $backend
    try {
        $ldflags = "-s -w -X $versionPackage.Version=Fileway-$ServerVersion -X $versionPackage.CommitSHA=$commit"
        & go build -trimpath -buildvcs=true -ldflags $ldflags -o $executable .
        if ($LASTEXITCODE -ne 0) { throw 'Go server build failed.' }
    }
    finally { Pop-Location }
}
finally { $env:CGO_ENABLED = $previousCgo }
if (-not (Test-Path -LiteralPath $executable)) { throw 'Go server build produced no executable.' }
$sourceStatus = & git -C $repositoryRoot status --porcelain=v1 --untracked-files=normal -- server/backend server/frontend/src server/frontend/public
if ($LASTEXITCODE -ne 0) { throw 'Cannot resolve the source working tree state.' }
$dirty = [bool]$sourceStatus
[ordered]@{
    serverVersion = $ServerVersion
    buildCommit = $commit
    workingTreeDirty = $dirty
    architecture = 'win-x64'
    goVersion = (& go version)
    webAssets = [ordered]@{ fileCount = $webFiles.Count; totalBytes = $webBytes }
    sha256 = (Get-FileHash -LiteralPath $executable -Algorithm SHA256).Hash.ToLowerInvariant()
} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $outputDirectory 'server-build.json') -Encoding utf8
Write-Output $executable
