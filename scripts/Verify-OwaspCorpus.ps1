param([switch] $RestoreMissing)

$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../src/main/resources/corpus/owasp-backend-v1'
$manifest = Get-Content -Raw -Encoding UTF8 (Join-Path $root 'manifest.json') | ConvertFrom-Json
if ($manifest.revision -cnotmatch '^[0-9a-f]{40}$' -or @($manifest.documents).Count -ne 38) {
    throw 'Invalid OWASP snapshot manifest.'
}

$entries = @($manifest.documents) + $manifest.licenseFile
foreach ($entry in $entries) {
    if ($entry.path -cnotmatch '^(LICENSE\.md|cheatsheets/[A-Za-z0-9_-]+\.md)$' -or
        $entry.sha256 -cnotmatch '^[0-9a-f]{64}$') {
        throw 'Invalid path or checksum in the OWASP snapshot manifest.'
    }
    $path = Join-Path $root $entry.path
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) {
        if (!$RestoreMissing) { throw "Missing $($entry.path)" }
        $url = "https://raw.githubusercontent.com/OWASP/CheatSheetSeries/$($manifest.revision)/$($entry.path)"
        $temp = [IO.Path]::GetTempFileName()
        try {
            Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $temp
            if ((Get-FileHash -LiteralPath $temp -Algorithm SHA256).Hash -ine $entry.sha256) {
                throw "Downloaded file has the wrong hash for $($entry.path)"
            }
            [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
            Move-Item -LiteralPath $temp -Destination $path
        } finally {
            if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp }
        }
    }
    if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ine $entry.sha256) {
        throw "SHA-256 mismatch for $($entry.path)"
    }
}

$actual = @(Get-ChildItem -LiteralPath (Join-Path $root 'cheatsheets') -File -Filter '*.md' |
    ForEach-Object { "cheatsheets/$($_.Name)" } | Sort-Object)
$expected = @($manifest.documents.path | Sort-Object)
if (Compare-Object $expected $actual -CaseSensitive) { throw 'The Markdown files do not match the manifest.' }
Write-Output "Verified $($manifest.documents.Count) cheat sheets and LICENSE.md at $($manifest.revision)."
