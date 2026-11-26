param(
    [string] $BaseUrl = 'http://localhost:8080',
    [ValidateRange(1, 38)] [int] $Limit = 38
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'Verify-OwaspCorpus.ps1')
$root = Join-Path $PSScriptRoot '../src/main/resources/corpus/owasp-backend-v1'
$manifest = Get-Content -Raw -Encoding UTF8 (Join-Path $root 'manifest.json') | ConvertFrom-Json
$documentsUrl = "$($BaseUrl.TrimEnd('/'))/api/v1/documents"
$indexed = 0
$reused = 0
$chunks = 0

foreach ($entry in ($manifest.documents | Select-Object -First $Limit)) {
    $content = [IO.File]::ReadAllText((Join-Path $root $entry.path))
    $title = [IO.Path]::GetFileNameWithoutExtension($entry.path).Replace('_', ' ')
    $body = @{ title = $title; sourceUri = $entry.publishedUrl; content = $content } | ConvertTo-Json -Compress
    $response = Invoke-WebRequest -UseBasicParsing -Uri $documentsUrl -Method Post -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($body)) -TimeoutSec 30
    $submission = $response.Content | ConvertFrom-Json
    if ($submission.contentHash -cne $entry.sha256) {
        throw "The application returned an unexpected content hash for $($entry.path)"
    }
    $statusUrl = "$documentsUrl/$($submission.documentId)/status"
    $deadline = [DateTimeOffset]::UtcNow.AddMinutes(5)
    do {
        $status = Invoke-RestMethod -Uri $statusUrl -TimeoutSec 20
        if ($status.status -in 'READY', 'FAILED') { break }
        Start-Sleep -Seconds 2
    } while ([DateTimeOffset]::UtcNow -lt $deadline)

    if ($status.status -ne 'READY' -or $status.chunkCount -le 0) {
        throw "Stopped at $($entry.sourceKey) ($($submission.documentId)): $($status.status). Check the app log and rerun the same command when ready."
    }

    $chunks += $status.chunkCount
    if ($response.StatusCode -eq 200) { $reused++ } else { $indexed++ }
    Write-Output "$($entry.sourceKey) READY id=$($submission.documentId) chunks=$($status.chunkCount) POST=$($response.StatusCode)"
}
Write-Output "Corpus import complete. READY=$($indexed + $reused) submitted=$indexed reused=$reused chunks=$chunks"
