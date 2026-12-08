param(
    [int]$Port = 0
)

$ErrorActionPreference = "Stop"
$EngineDir = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ConfigFile = Join-Path $EngineDir "config.yaml"

if ($Port -eq 0) {
    $Port = 8080
    if (Test-Path $ConfigFile) {
        Get-Content $ConfigFile | ForEach-Object {
            if ($_ -match '^\s*port\s*:\s*(\d+)') { $Port = [int]$Matches[1] }
        }
    }
}

$SolrCmd = Join-Path $EngineDir "solr\bin\solr.cmd"
Write-Host "== Stopping Analytics Engine on port $Port =="
& $SolrCmd stop -p $Port
