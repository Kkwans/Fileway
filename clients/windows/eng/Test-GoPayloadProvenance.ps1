# Guards against mixing stale build output, not against forged receipts.
function Get-PackagingSourceCommit {
    param([Parameter(Mandatory)][string] $Repository)

    if (-not (Test-Path -LiteralPath (Join-Path $Repository '.git'))) {
        throw 'Run packaging from the committed Windows checkout that built these files.'
    }
    # A linked worktree has a .git file. Let Git resolve it, but reject an
    # environment override that could make -C select a different tree or index.
    foreach ($name in 'GIT_DIR', 'GIT_COMMON_DIR', 'GIT_WORK_TREE', 'GIT_INDEX_FILE') {
        if ([Environment]::GetEnvironmentVariable($name)) {
            throw 'Clear Git repository overrides before packaging.'
        }
    }
    $commit = & git -C $Repository rev-parse --verify HEAD
    if ($LASTEXITCODE -ne 0 -or $commit -isnot [string] -or $commit -cnotmatch '^[0-9a-f]{40}\z') {
        throw 'Cannot resolve the packaging checkout commit.'
    }
    # git status may refresh the index unless optional writes are disabled.
    $status = & git --no-optional-locks -C $Repository -c core.fsmonitor=false status --porcelain=v1 --untracked-files=normal
    if ($LASTEXITCODE -ne 0) { throw 'Cannot check the packaging checkout state.' }
    if ($status) { throw 'Packaging checkout must be clean. Rebuild from the intended commit before packaging.' }
    return $commit
}

function Test-WindowsX64ExecutableHeader {
    param([Parameter(Mandatory)][IO.Stream] $Stream)

    if ($Stream.Length -lt 88) { return $false }
    $reader = [IO.BinaryReader]::new($Stream, [Text.Encoding]::UTF8, $true)
    try {
        if ($reader.ReadUInt16() -ne 0x5a4d) { return $false } # MZ
        $Stream.Position = 60
        $peOffset = $reader.ReadUInt32()
        if ($peOffset -lt 64 -or $peOffset -gt ($Stream.Length - 26)) { return $false }
        $Stream.Position = $peOffset
        if ($reader.ReadUInt32() -ne 0x00004550 -or $reader.ReadUInt16() -ne 0x8664) { return $false } # PE, AMD64
        $Stream.Position = $peOffset + 20
        $optionalSize = $reader.ReadUInt16()
        $characteristics = $reader.ReadUInt16()
        return ($optionalSize -ge 112 -and ($peOffset + 24L + $optionalSize) -le $Stream.Length -and
            ($characteristics -band 0x2002) -eq 2 -and $reader.ReadUInt16() -eq 0x020b) # executable, not DLL; PE32+
    }
    finally { $reader.Dispose() }
}

function Assert-GoPayloadProvenance {
    param(
        [Parameter(Mandatory)][string] $Repository,
        [Parameter(Mandatory)][string] $PublishRoot,
        [Parameter(Mandatory)][AllowEmptyCollection()][object[]] $PayloadFiles
    )

    $commit = Get-PackagingSourceCommit -Repository $Repository
    $requiredNames = 'host-build.json', 'server-build.json', 'fileway-host.exe', 'fileway-server.exe'
    $topLevelFiles = @{}
    $root = [IO.Path]::TrimEndingDirectorySeparator($PublishRoot)
    foreach ($file in $PayloadFiles) {
        if ($file.DirectoryName -ine $root -or $file.Name -notin $requiredNames) { continue }
        if ($topLevelFiles.ContainsKey($file.Name)) { throw 'Publish input contains ambiguous Go build filenames.' }
        $topLevelFiles[$file.Name] = $file
    }
    $digests = @{}
    foreach ($name in 'Host', 'Server') {
        $kind = $name.ToLowerInvariant()
        $receiptName = "$kind-build.json"
        $executableName = "fileway-$kind.exe"
        foreach ($fileName in $receiptName, $executableName) {
            if (-not $topLevelFiles.ContainsKey($fileName)) { throw "$name build files are missing from the publish input." }
        }

        $file = [IO.File]::Open($topLevelFiles[$receiptName].FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
        try {
            if ($file.Length -eq 0 -or $file.Length -gt 65536) { throw "$name build receipt is invalid." }
            $bytes = [byte[]]::new([int]$file.Length)
            $file.ReadExactly($bytes)
        }
        finally { $file.Dispose() }
        $offset = if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xef -and $bytes[1] -eq 0xbb -and $bytes[2] -eq 0xbf) { 3 } else { 0 }
        try {
            $json = [Text.UTF8Encoding]::new($false, $true).GetString($bytes, $offset, $bytes.Length - $offset)
            $document = [Text.Json.JsonDocument]::Parse($json)
        }
        catch { throw "$name build receipt is invalid." }
        try {
            $fields = [Collections.Generic.Dictionary[string,Text.Json.JsonElement]]::new([StringComparer]::Ordinal)
            $fieldNames = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
            if ($document.RootElement.ValueKind -ne [Text.Json.JsonValueKind]::Object) { throw "$name build receipt is invalid." }
            foreach ($field in $document.RootElement.EnumerateObject()) {
                if (-not $fieldNames.Add($field.Name)) { throw "$name build receipt is invalid." }
                $fields[$field.Name] = $field.Value
            }
            foreach ($field in 'buildCommit', 'architecture', 'sha256') {
                if (-not $fields.ContainsKey($field) -or $fields[$field].ValueKind -ne [Text.Json.JsonValueKind]::String) {
                    throw "$name build receipt is invalid."
                }
            }
            if (-not $fields.ContainsKey('workingTreeDirty') -or $fields['workingTreeDirty'].ValueKind -notin [Text.Json.JsonValueKind]::True,[Text.Json.JsonValueKind]::False -or
                $fields['buildCommit'].GetString() -cnotmatch '^[0-9a-f]{40}\z' -or
                $fields['architecture'].GetString() -cne 'win-x64' -or
                $fields['sha256'].GetString() -cnotmatch '^[0-9a-f]{64}\z') {
                throw "$name build receipt is invalid."
            }
            if ($fields['workingTreeDirty'].GetBoolean()) { throw "$name build receipt marks a dirty source. Rebuild from a clean checkout." }
            if ($fields['buildCommit'].GetString() -cne $commit) { throw "$name build receipt commit does not match the packaging checkout. Rebuild from the intended commit." }
            $expectedHash = $fields['sha256'].GetString()
        }
        finally { $document.Dispose() }
        $file = [IO.File]::Open($topLevelFiles[$executableName].FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
        try {
            if (-not (Test-WindowsX64ExecutableHeader -Stream $file)) { throw "$name executable is not Windows x64." }
            $file.Position = 0
            $actualHash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($file)).ToLowerInvariant()
        }
        finally { $file.Dispose() }
        if ($actualHash -cne $expectedHash) { throw "$name executable hash mismatch. Rebuild the matching publish output." }
        $digests[$receiptName] = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
        $digests[$executableName] = $actualHash
    }
    return $digests
}
