# Validates the media DLL inclusion set and bytes, not G5/legal approval or native playback.
function Assert-LockedMediaBuildInput {
    param(
        [Parameter(Mandatory)][string] $MediaRoot,
        [Parameter(Mandatory)][string] $LockPath
    )

    $root = [IO.Path]::GetFullPath($MediaRoot)
    if ($root -match '^[A-Za-z]:.*:' -or ($root -split '[\\/]' | Where-Object { $_ -match '[. ]$' })) {
        throw 'Publish media runtime path must not use an alternate data stream or ambiguous trailing characters.'
    }
    if ($root.StartsWith('\\', [StringComparison]::Ordinal) -or
        [IO.DriveInfo]::new([IO.Path]::GetPathRoot($root)).DriveType -eq [IO.DriveType]::Network) {
        throw 'Publish media runtime must be on a local filesystem.'
    }
    $ancestry = [Collections.Generic.Stack[string]]::new()
    for ($path = $root; $path; $path = [IO.Path]::GetDirectoryName($path)) { $ancestry.Push($path) }
    while ($ancestry.Count -gt 0) {
        $directory = Get-Item -LiteralPath $ancestry.Pop() -Force -ErrorAction SilentlyContinue
        if (-not $directory -or -not $directory.PSIsContainer) {
            throw 'Publish media runtime directory is missing or is not a directory.'
        }
        if (($directory.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
            throw 'Publish media runtime must not traverse reparse points.'
        }
    }

    $manifest = Get-Item -LiteralPath (Join-Path $root 'runtime-lock.json') -Force -ErrorAction SilentlyContinue
    if ($manifest -and ($manifest.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Media runtime locks must be regular files.'
    }
    # The app project copies only DLLs directly in this source root, into media/.
    $files = @(Get-ChildItem -LiteralPath $root -Force -File -Filter '*.dll')
    $null = Assert-LockedMediaDllSet -MediaRoot $root -LockPath $LockPath -PayloadFiles $files -ReportSetDifferences
}

function Assert-LockedMediaPayload {
    param(
        [Parameter(Mandatory)][string] $PublishRoot,
        [Parameter(Mandatory)][string] $LockPath,
        [Parameter(Mandatory)][AllowEmptyCollection()][object[]] $PayloadFiles
    )

    return Assert-LockedMediaDllSet -MediaRoot (Join-Path $PublishRoot 'media') -LockPath $LockPath -PayloadFiles $PayloadFiles
}

function Assert-LockedMediaDllSet {
    param(
        [Parameter(Mandatory)][string] $MediaRoot,
        [Parameter(Mandatory)][string] $LockPath,
        [Parameter(Mandatory)][AllowEmptyCollection()][object[]] $PayloadFiles,
        [switch] $ReportSetDifferences
    )

    $media = $MediaRoot
    $bundledLock = Join-Path $media 'runtime-lock.json'
    if (-not (Test-Path -LiteralPath $LockPath -PathType Leaf)) {
        throw 'The reviewed media runtime lock is missing.'
    }
    if (-not (Test-Path -LiteralPath $bundledLock -PathType Leaf)) {
        throw 'The bundled media runtime lock is missing.'
    }
    $reviewed = Get-Item -LiteralPath $LockPath -Force
    $bundled = Get-Item -LiteralPath $bundledLock -Force
    if (($reviewed.Attributes -bor $bundled.Attributes) -band [IO.FileAttributes]::ReparsePoint) {
        throw 'Media runtime locks must be regular files.'
    }
    $lockBytes = [IO.File]::ReadAllBytes($reviewed.FullName)
    $lockSha256 = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($lockBytes)).ToLowerInvariant()
    if ((Get-FileHash -LiteralPath $bundled.FullName -Algorithm SHA256).Hash -ine $lockSha256) {
        throw 'Bundled media lock does not match the reviewed media runtime lock.'
    }

    $lock = [Text.Encoding]::UTF8.GetString($lockBytes) | ConvertFrom-Json -AsHashtable
    if ($lock['architecture'] -cne 'ucrt64-x86_64') {
        throw 'Reviewed media lock is not UCRT64 x64.'
    }
    if ($lock['runtimeFiles'] -isnot [array]) {
        throw 'Reviewed media lock does not contain a runtime file inventory.'
    }
    $expected = [Collections.Generic.Dictionary[string,string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($record in $lock['runtimeFiles']) {
        if ($record -isnot [Collections.IDictionary]) { throw 'Reviewed media lock has an invalid or duplicate DLL entry.' }
        $name = $record['file']
        $sha256 = $record['sha256']
        if ($name -isnot [string] -or $name -cnotmatch '^[A-Za-z0-9][A-Za-z0-9._+-]*\.dll\z' -or
            $name -match '^(?:CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])\.' -or
            $sha256 -isnot [string] -or $sha256 -cnotmatch '^[0-9a-f]{64}\z' -or
            -not $expected.TryAdd($name, $sha256)) {
            throw 'Reviewed media lock has an invalid or duplicate DLL entry.'
        }
    }
    if (-not $expected.ContainsKey('libmpv-2.dll')) {
        throw 'Reviewed media lock does not list libmpv-2.dll.'
    }

    $dlls = @{}
    foreach ($entry in $PayloadFiles) {
        $relative = [IO.Path]::GetRelativePath($media, $entry.FullName)
        if ($relative -eq '..' -or $relative.StartsWith('..\', [StringComparison]::Ordinal) -or
            $relative.StartsWith('../', [StringComparison]::Ordinal) -or $entry.Extension -ine '.dll') { continue }
        if ([IO.Path]::GetFileName($relative) -cne $relative) {
            throw 'Media runtime DLLs must be directly under media.'
        }
        if ($dlls.ContainsKey($relative)) { throw 'Media runtime DLL set does not match the reviewed lock.' }
        $dlls[$relative] = $entry
    }
    if ($dlls.Count -ne $expected.Count -or @($dlls.Keys | Where-Object { -not $expected.ContainsKey($_) }).Count -ne 0) {
        $message = 'Media runtime DLL set does not match the reviewed lock.'
        if ($ReportSetDifferences) {
            $extra = @($dlls.Keys | Where-Object { -not $expected.ContainsKey($_) } | Sort-Object)
            $missing = @($expected.Keys | Where-Object { -not $dlls.ContainsKey($_) } | Sort-Object)
            if ($missing.Count -gt 0) {
                $message += " Missing ($($missing.Count)): $(($missing | Select-Object -First 8) -join ', ')."
            }
            if ($extra.Count -gt 0) {
                $message += " Unexpected ($($extra.Count)): $(($extra | Select-Object -First 8) -join ', ')."
            }
        }
        throw $message
    }
    foreach ($name in $expected.Keys) {
        $entry = $dlls[$name]
        if (($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
            throw 'Media runtime DLLs must be regular files.'
        }
        if ((Get-FileHash -LiteralPath $entry.FullName -Algorithm SHA256).Hash -ine $expected[$name]) {
            throw "Media runtime DLL hash mismatch: $name."
        }
    }

    # Reuse the validated digests during staging: a source replaced after
    # preflight must not be packaged as long as the replacement copies cleanly.
    $digests = @{}
    $digests[('media\runtime-lock.json')] = $lockSha256
    foreach ($name in $expected.Keys) { $digests[('media\' + $name)] = $expected[$name] }
    return $digests
}
