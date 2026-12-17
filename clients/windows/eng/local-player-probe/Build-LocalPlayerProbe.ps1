#requires -Version 7.2
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$WindowsSource,
    [Parameter(Mandatory)][string]$ToolsRoot,
    [Parameter(Mandatory)][string]$EvidenceRoot,
    [Parameter(Mandatory)][string]$ProvisionedArtifacts,
    [Parameter(Mandatory)][string]$OfflinePackages,
    [Parameter(Mandatory)][string]$MediaRuntime
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$source=(Resolve-Path -LiteralPath $WindowsSource).Path
$evidence=(Resolve-Path -LiteralPath $EvidenceRoot).Path
$repo=(Resolve-Path -LiteralPath (Join-Path $source '..\..')).Path
$repoPrefix=$repo+[IO.Path]::DirectorySeparatorChar
if ($evidence.StartsWith($repoPrefix,[StringComparison]::OrdinalIgnoreCase) -or
    $evidence.Equals($repo,[StringComparison]::OrdinalIgnoreCase) -or
    $evidence.Contains('\\') -or (Get-Item -LiteralPath $evidence).Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)) {
    throw 'Evidence must be in a separate local, non-reparse directory, outside source.'
}
if ((git -C $repo rev-parse --is-inside-work-tree) -ne 'true' -or $LASTEXITCODE) { throw 'Expected an isolated source worktree.' }
$branch=git -C $repo branch --show-current
if ($LASTEXITCODE -or $branch -notmatch '(?:^|[/_-])(?:native-player-probe|local-player-probe)(?:[/_-]|$)') { throw 'Dedicated local-player-probe branch required.' }
if (Test-Path -LiteralPath (Join-Path $evidence 'build-receipt.json')) { throw 'Remove stale receipt only after verifying it belongs to this artifact tree.' }
$projectSource=Join-Path $source 'src\Fileway.App'
$app=Join-Path $projectSource 'App.xaml.cs'
$player=Join-Path $projectSource 'MediaSurfaces\PlayerWindow.cs'
$overlay=Join-Path $projectSource 'MediaSurfaces\PlayerOverlayWindow.cs'
$menu=Join-Path $projectSource 'MediaSurfaces\PlayerSettingsWindow.cs'
$entry=Join-Path $projectSource 'LocalPlayerProbe.cs'
$tracked=@($app,$player,$overlay,$menu)
if (Test-Path -LiteralPath $entry) { throw 'Temporary probe source must not already exist.' }
$backups=@{}
foreach ($path in $tracked) {
    $relative=[IO.Path]::GetRelativePath($repo,$path).Replace('\','/')
    git -C $repo diff HEAD --quiet -- $relative
    if ($LASTEXITCODE) { throw 'No pending product changes allowed in the probe paths.' }
    $backups[$path]=[IO.File]::ReadAllBytes($path)
}
function Replace-Exact([string]$Content,[string]$From,[string]$To) {
    if (([regex]::Matches($Content,[regex]::Escape($From))).Count -ne 1) { throw "Probe anchor changed: $From" }
    $Content.Replace($From,$To)
}
$utf8=[Text.UTF8Encoding]::new($false)
$changes=@{}
$changes[$app]=Replace-Exact ([IO.File]::ReadAllText($app)) 'protected override void OnLaunched(LaunchActivatedEventArgs args)' 'private void ProductStartDisabled(LaunchActivatedEventArgs args)'
$changes[$player]=Replace-Exact ([IO.File]::ReadAllText($player)) '_systemMedia = SystemMediaController.TryCreate(_window,' '_systemMedia = SuppressProbeSystemMedia(_window,'
$changes[$player]=Replace-Exact $changes[$player] 'public nint ParentHwnd => _child;' ('public nint ParentHwnd => _child;' + "
    internal PlayerOverlayWindow ProbeOverlay => _overlay;
    internal PlaybackResponsivenessDiagnostics? ProbeDiagnostics => _responsiveness;
    // No session-wide Windows hardware-key, media overlay or transport-control registration.
    private static SystemMediaController? SuppressProbeSystemMedia(nint hwnd, Action play, Action pause, Action next, Action previous, Action stop) => null;")
$changes[$overlay]=Replace-Exact ([IO.File]::ReadAllText($overlay)) 'internal ScreenboxPlayerControls PlayerControls => _controls;' ('internal ScreenboxPlayerControls PlayerControls => _controls;' + "
    internal PlayerSettingsWindow? ProbeSettings => _settingsWindow;")
$changes[$menu]=Replace-Exact ([IO.File]::ReadAllText($menu)) 'internal nint Hwnd => _closed ? 0 : _window;' ('internal nint Hwnd => _closed ? 0 : _window;' + "
    internal string? ProbeMenuType => _playerMenuContent?.GetType().Name;")
$tpl=Join-Path $PSScriptRoot 'LocalPlayerProbe.cs'
$revision=git -C $repo rev-parse HEAD
if ($LASTEXITCODE) { throw 'Git revision not available.' }
Push-Location $source
try {
    . (Join-Path $source 'eng\Use-WindowsEnvironment.ps1') -ToolsRoot $ToolsRoot -ArtifactsRoot $evidence
    $env:DOTNET_CLI_WORKLOAD_UPDATE_NOTIFY_DISABLE='true'
    $env:DOTNET_CLI_HOME=Join-Path $evidence 'dotnet-home'
    foreach ($component in 'host','server') {
        $name="fileway-$component.exe"
        $from=Join-Path $ProvisionedArtifacts "$component\Debug"
        $manifest="$component-build.json"
        $sha=(Get-Content -LiteralPath (Join-Path $from $manifest) -Raw | ConvertFrom-Json).sha256
        $to=Join-Path $evidence "$component\Debug"
        [void][IO.Directory]::CreateDirectory($to)
        foreach($item in @($name,$manifest)) {
            if (-not (Test-Path -LiteralPath (Join-Path $to $item))) {
                Copy-Item -LiteralPath (Join-Path $from $item) -Destination $to
            }
        }
        if ((Get-FileHash -LiteralPath (Join-Path $from $name)).Hash -ne $sha -or
            (Get-FileHash -LiteralPath (Join-Path $to $name)).Hash -ne $sha -or
            (Get-FileHash -LiteralPath (Join-Path $to $manifest)).Hash -ne (Get-FileHash -LiteralPath (Join-Path $from $manifest)).Hash) {
            throw 'Bundled compile-time fixtures differ from provisioned receipts.'
        }
    }
    # The generated binary does not launch either Go component. They only satisfy the product project's build validation.
    foreach ($path in $tracked) {
        [IO.File]::WriteAllText($path,$changes[$path],$utf8)
    }
    Copy-Item -LiteralPath $tpl -Destination $entry
    $proj=Join-Path $projectSource 'Fileway.App.csproj'
    & dotnet restore $proj -p:Platform=x64 --locked-mode --source $OfflinePackages -p:NuGetAudit=false --nologo *> (Join-Path $evidence 'restore.log')
    if ($LASTEXITCODE) { Get-Content (Join-Path $evidence 'restore.log') -Tail 30; throw 'Locked offline restore failed.' }
    & dotnet build $proj -c Debug -p:Platform=x64 "-p:FilewayMediaRuntimeRoot=$MediaRuntime" --no-restore --nologo -m:2 -nr:false *> (Join-Path $evidence 'build.log')
    $exitCode=$LASTEXITCODE
    Get-Content (Join-Path $evidence 'build.log') -Tail 23
    if ($exitCode) { throw "Probe build failed: $exitCode" }
    $base=Join-Path $evidence 'bin\Fileway.App\x64\Debug\net10.0-windows10.0.26100.0\win-x64'
    $exe=Join-Path $base 'Fileway.App.exe'
    $dll=Join-Path $base 'Fileway.App.dll'
    $mpv=Join-Path $base 'media\libmpv-2.dll'
    if ((Get-FileHash -LiteralPath $mpv).Hash -ne (Get-FileHash -LiteralPath (Join-Path $MediaRuntime 'libmpv-2.dll')).Hash) { throw 'Native libmpv changed.' }
    $productOverlay=foreach ($path in $tracked) { [ordered]@{
        relativePath=[IO.Path]::GetRelativePath($repo,$path).Replace('\','/')
        before=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($backups[$path]))
        probe=(Get-FileHash -LiteralPath $path).Hash
    } }
    [ordered]@{ schemaVersion=1; scope='non-input desktop probe only'; commit=$revision;
        source=(Get-FileHash -LiteralPath $tpl).Hash; exe=(Get-FileHash -LiteralPath $exe).Hash;
        dll=(Get-FileHash -LiteralPath $dll).Hash; mpv=(Get-FileHash -LiteralPath $mpv).Hash;
        productionEntrypointDisabled=$true; systemMediaDisabled=$true; overlays=@($productOverlay) } |
        ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $evidence 'build-receipt.json') -Encoding utf8NoBOM
} finally {
    foreach ($path in $tracked) {
        [IO.File]::WriteAllBytes($path,$backups[$path])
    }
    if (Test-Path -LiteralPath $entry) { Remove-Item -LiteralPath $entry }
    Pop-Location
}
