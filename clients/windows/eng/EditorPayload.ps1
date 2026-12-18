# Markdown build snapshot and the shared curated Ace payload; not release signatures.
function Get-CodePreviewModules {
    @('ace', 'theme-github_light_default', 'theme-tomorrow_night',
        'mode-csharp', 'mode-c_cpp', 'mode-golang', 'mode-json', 'mode-javascript', 'mode-typescript',
        'mode-python', 'mode-java', 'mode-kotlin', 'mode-rust', 'mode-sh', 'mode-batchfile',
        'mode-powershell', 'mode-sql', 'mode-html', 'mode-css', 'mode-xml', 'mode-yaml', 'mode-toml', 'mode-ini')
}

function Get-MarkdownEditorInputs {
    @('package.json', 'pnpm-lock.yaml', 'vite.config.js', 'index.html', 'editor.js', 'editor.css')
}

function Copy-MarkdownEditorInputs([string] $EditorSource, [string] $WorkDirectory) {
    $work = Get-Item -LiteralPath $WorkDirectory -Force -ErrorAction SilentlyContinue
    if ($work -and (-not $work.PSIsContainer -or ($work.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
        throw 'Markdown editor work area must be an ordinary directory.'
    }
    $names = Get-MarkdownEditorInputs
    foreach ($name in $names) {
        $item = Get-Item -LiteralPath (Join-Path $WorkDirectory $name) -Force -ErrorAction SilentlyContinue
        if ($item -and ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
            throw "Markdown editor build input $name must be an ordinary file."
        }
    }
    New-Item -ItemType Directory -Path $WorkDirectory -Force | Out-Null
    foreach ($name in $names) {
        Copy-Item -LiteralPath (Join-Path $EditorSource $name) -Destination (Join-Path $WorkDirectory $name) -Force
    }
}

function Get-MarkdownEditorInputDigest([string] $EditorSource) {
    $lines = foreach ($name in Get-MarkdownEditorInputs) {
        $hash = (Get-FileHash -LiteralPath (Join-Path $EditorSource $name) -Algorithm SHA256).Hash.ToLowerInvariant()
        '{0}:{1}' -f $name, $hash
    }
    $bytes = [Text.Encoding]::UTF8.GetBytes(($lines -join [char]10))
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
}

function Test-MarkdownSnapshotPath([string] $Path) {
    if ($Path -cnotmatch '^[A-Za-z0-9][A-Za-z0-9._-]*(?:/[A-Za-z0-9][A-Za-z0-9._-]*)*\z') { return $false }
    foreach ($part in $Path.Split('/')) {
        if ($part.EndsWith('.') -or $part -match '^(?:CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(?:\.|\z)') { return $false }
    }
    return $true
}

function Assert-MarkdownMinimumInventory([string[]] $Names) {
    foreach ($name in 'index.html', 'MarkdownEditor-LICENSE.md') {
        if ($name -cnotin $Names) { throw "Markdown editor snapshot is missing $name." }
    }
    foreach ($extension in '.js', '.css') {
        if (-not ($Names | Where-Object { $_ -cmatch '^assets/' -and $_.EndsWith($extension, [StringComparison]::Ordinal) })) {
            throw "Markdown editor snapshot is missing generated $extension assets."
        }
    }
}

function Assert-MarkdownOutputDirectory([string] $Dist) {
    $root = Get-Item -LiteralPath $Dist -Force
    if (-not $root.PSIsContainer -or ($root.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Markdown editor output must be an ordinary directory.'
    }
    $entries = @(Get-ChildItem -LiteralPath $root.FullName -Recurse -Force)
    if ($entries | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }) {
        throw 'Markdown editor output must not contain reparse points.'
    }
}

function Write-MarkdownEditorSnapshot([string] $Dist, [string] $InputDigest) {
    Assert-MarkdownOutputDirectory $Dist
    $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $files = foreach ($file in Get-ChildItem -LiteralPath $Dist -Recurse -Force -File | Sort-Object FullName) {
        $name = [IO.Path]::GetRelativePath($Dist, $file.FullName).Replace('\', '/')
        if (-not (Test-MarkdownSnapshotPath $name) -or -not $names.Add($name) -or
            $name -ieq 'editor-build.json' -or $file.Length -eq 0) {
            throw 'Markdown editor output contains an invalid, empty or duplicate asset.'
        }
        [ordered]@{ path = $name; sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant() }
    }
    Assert-MarkdownMinimumInventory @($files | ForEach-Object { $_.path })
    [ordered]@{ schema = 'fileway-markdown-v1'; inputSha256 = $InputDigest; files = @($files) } |
        ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $Dist 'editor-build.json') -Encoding utf8
}

function Get-EditorPayloadHashes {
    param(
        [Parameter(Mandatory)][string] $PublishRoot,
        [Parameter(Mandatory)][string] $EditorSource,
        [Parameter(Mandatory)][AllowEmptyCollection()][object[]] $PayloadFiles
    )
    $markdown = 'Assets/MarkdownEditor/'
    $ace = 'Assets/CodePreview/'
    $receiptName = $markdown + 'editor-build.json'
    $markdownLicense = 'licenses/MarkdownEditor-LICENSE.md'
    $aceLicense = 'licenses/Ace-BSD-3-Clause.txt'
    $published = [Collections.Generic.Dictionary[string,IO.FileInfo]]::new([StringComparer]::Ordinal)
    $aliases = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($file in $PayloadFiles) {
        $path = [IO.Path]::GetRelativePath($PublishRoot, $file.FullName).Replace('\', '/')
        if (-not ($path.StartsWith($markdown, [StringComparison]::OrdinalIgnoreCase) -or
            $path.StartsWith($ace, [StringComparison]::OrdinalIgnoreCase) -or $path -in $markdownLicense, $aceLicense)) { continue }
        if (-not $aliases.Add($path) -or -not (Test-MarkdownSnapshotPath $path) -or
            $file.Length -eq 0 -or ($file.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw 'Editor publish input contains an invalid, empty or duplicate asset.'
        }
        $published[$path] = $file
    }
    $aceFiles = @('preview.html', 'preview.css', 'preview.js' | ForEach-Object { $ace + $_ })
    $aceFiles += @(Get-CodePreviewModules | ForEach-Object { $ace + 'ace/' + $_ + '.js' })
    $digests = @{}
    foreach ($path in $aceFiles + $aceLicense) {
        if (-not $published.ContainsKey($path)) { throw "Code preview publish input is missing $path." }
        $digests[$path.Replace('/', '\')] = (Get-FileHash -LiteralPath $published[$path].FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }

    if (-not $published.ContainsKey($receiptName)) { throw 'Markdown editor build snapshot is missing. Run the existing Windows build and publish workflow.' }
    $stream = [IO.File]::Open($published[$receiptName].FullName, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try {
        if ($stream.Length -eq 0 -or $stream.Length -gt 1048576) { throw 'Markdown editor build snapshot is invalid.' }
        $bytes = [byte[]]::new([int]$stream.Length)
        $stream.ReadExactly($bytes)
    }
    finally { $stream.Dispose() }
    $offset = if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xef -and $bytes[1] -eq 0xbb -and $bytes[2] -eq 0xbf) { 3 } else { 0 }
    try {
        $json = [Text.UTF8Encoding]::new($false, $true).GetString($bytes, $offset, $bytes.Length - $offset)
        $doc = [Text.Json.JsonDocument]::Parse($json)
    }
    catch { throw 'Markdown editor build snapshot is invalid.' }
    try {
        $fields = Read-EditorSnapshotObject $doc.RootElement
        if (-not $fields.ContainsKey('schema') -or -not $fields.ContainsKey('inputSha256') -or -not $fields.ContainsKey('files') -or
            $fields['schema'].ValueKind -ne [Text.Json.JsonValueKind]::String -or $fields['schema'].GetString() -cne 'fileway-markdown-v1' -or
            $fields['inputSha256'].ValueKind -ne [Text.Json.JsonValueKind]::String -or $fields['files'].ValueKind -ne [Text.Json.JsonValueKind]::Array) {
            throw 'Markdown editor build snapshot is invalid.'
        }
        if ($fields['inputSha256'].GetString() -cne (Get-MarkdownEditorInputDigest $EditorSource)) {
            throw 'Markdown editor build snapshot does not match the current editor inputs. Rebuild the intended publish output.'
        }
        $digests[$receiptName.Replace('/', '\')] = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes)).ToLowerInvariant()
        $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
        foreach ($record in $fields['files'].EnumerateArray()) {
            $entry = Read-EditorSnapshotObject $record
            if (-not $entry.ContainsKey('path') -or -not $entry.ContainsKey('sha256') -or
                $entry['path'].ValueKind -ne [Text.Json.JsonValueKind]::String -or
                $entry['sha256'].ValueKind -ne [Text.Json.JsonValueKind]::String) { throw 'Markdown editor build snapshot is invalid.' }
            $name = $entry['path'].GetString()
            $hash = $entry['sha256'].GetString()
            if (-not (Test-MarkdownSnapshotPath $name) -or -not $names.Add($name) -or
                $name -ieq 'editor-build.json' -or $hash -cnotmatch '^[0-9a-f]{64}\z') {
                throw 'Markdown editor build snapshot has an invalid or duplicate asset entry.'
            }
            $path = if ($name -ceq 'MarkdownEditor-LICENSE.md') { $markdownLicense } else { $markdown + $name }
            if (-not $published.ContainsKey($path)) { throw "Markdown editor publish input is missing $path." }
            if ((Get-FileHash -LiteralPath $published[$path].FullName -Algorithm SHA256).Hash -ine $hash) {
                throw "Markdown editor asset hash mismatch: $path."
            }
            $digests[$path.Replace('/', '\')] = $hash
        }
        Assert-MarkdownMinimumInventory @($names)
    }
    finally { $doc.Dispose() }
    if ($published.Count -ne $digests.Count) { throw 'Editor publish input contains unlisted assets. Rebuild into a fresh publish directory.' }
    return $digests
}

function Read-EditorSnapshotObject([Text.Json.JsonElement] $Element) {
    if ($Element.ValueKind -ne [Text.Json.JsonValueKind]::Object) { throw 'Markdown editor build snapshot is invalid.' }
    $fields = [Collections.Generic.Dictionary[string,Text.Json.JsonElement]]::new([StringComparer]::Ordinal)
    $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($field in $Element.EnumerateObject()) {
        if (-not $names.Add($field.Name)) { throw 'Markdown editor build snapshot is invalid.' }
        $fields[$field.Name] = $field.Value
    }
    return ,$fields
}
