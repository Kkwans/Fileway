param(
    [Parameter(Mandatory)][string] $ArtifactsRoot,
    [switch] $Offline,
    [string] $StoreDirectory
)

$ErrorActionPreference = 'Stop'
$corepack = Get-Command corepack -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $corepack) { throw 'Code preview restore requires Node.js 24 with Corepack available on PATH.' }
$source = Join-Path $PSScriptRoot '../code-preview'
$manifestPath = Join-Path $source 'package.json'
$lock = Join-Path $source 'pnpm-lock.yaml'
$manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json

$outputRoot = Join-Path ([IO.Path]::GetFullPath($ArtifactsRoot)) 'code-preview'
$destination = Join-Path $outputRoot 'ace'
foreach ($existingPath in @($outputRoot, $destination)) {
    if (Test-Path -LiteralPath $existingPath) {
        $item = Get-Item -LiteralPath $existingPath -Force
        if (-not $item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw 'Code preview output is not an ordinary build directory. Choose a clean artifact directory.'
        }
    }
}
$modules = @('ace', 'theme-github_light_default', 'theme-tomorrow_night',
    'mode-csharp', 'mode-c_cpp', 'mode-golang', 'mode-json', 'mode-javascript', 'mode-typescript',
    'mode-python', 'mode-java', 'mode-kotlin', 'mode-rust', 'mode-sh', 'mode-batchfile',
    'mode-powershell', 'mode-sql', 'mode-html', 'mode-css', 'mode-xml', 'mode-yaml', 'mode-toml', 'mode-ini')
if (Test-Path -LiteralPath $destination) {
    $owned = @($modules | ForEach-Object { "$_.js" }) + 'LICENSE'
    foreach ($existing in Get-ChildItem -LiteralPath $destination -Force) {
        if ($existing.Name -cnotin $owned -or $existing.PSIsContainer -or
            ($existing.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw 'Code preview output contains files not owned by this build. Choose a clean artifact directory.'
        }
    }
}
$id = [Guid]::NewGuid().ToString('N')
$work = Join-Path $outputRoot "work-$id"
$previous = Join-Path $outputRoot "previous-$id"
$payload = Join-Path $work 'payload'
function Remove-OwnedDirectory([string] $path) {
    $probe = Get-Item -LiteralPath $path -Force
    if ($probe.Parent.FullName -cne $outputRoot -or ($probe.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Refusing to clean a path outside the generated code preview staging.'
    }
    Remove-Item -LiteralPath $probe.FullName -Recurse -Force
}

New-Item -ItemType Directory -Path $payload -Force | Out-Null
try {
    Copy-Item -LiteralPath $manifestPath, $lock -Destination $work
    # A failed/missing package must not leave a partial or unpublished asset set.
    $arguments = @($manifest.packageManager, '--dir', $work, 'install', '--frozen-lockfile', '--prod', '--ignore-scripts',
        '--ignore-workspace', '--verify-store-integrity')
    if ($Offline) { $arguments += '--offline' }
    if ($StoreDirectory) { $arguments += @('--store-dir', [IO.Path]::GetFullPath($StoreDirectory)) }
    & $corepack.Source @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "Could not restore locked Windows code preview (Ace $($manifest.dependencies.'ace-builds')). Check Corepack and access to the package registry or the cache; do not reuse Web node_modules."
    }

    $package = Join-Path $work 'node_modules/ace-builds'
    $resolved = Get-Content -LiteralPath (Join-Path $package 'package.json') -Raw | ConvertFrom-Json
    if ($resolved.name -cne 'ace-builds' -or $resolved.version -cne $manifest.dependencies.'ace-builds') {
        throw 'Installed Ace does not match the Windows code preview manifest.'
    }
    foreach ($module in $modules) {
        Copy-Item -LiteralPath (Join-Path $package "src-noconflict/$module.js") -Destination $payload
    }
    Copy-Item -LiteralPath (Join-Path $package 'LICENSE') -Destination $payload

    # Replace only the owned output after the complete locked payload is available.
    if (Test-Path -LiteralPath $destination) { Move-Item -LiteralPath $destination -Destination $previous }
    try { Move-Item -LiteralPath $payload -Destination $destination }
    catch {
        if (Test-Path -LiteralPath $previous) { Move-Item -LiteralPath $previous -Destination $destination }
        throw
    }
    if (Test-Path -LiteralPath $previous) { Remove-OwnedDirectory $previous }
}
finally {
    if (Test-Path -LiteralPath $work) { Remove-OwnedDirectory $work }
}
