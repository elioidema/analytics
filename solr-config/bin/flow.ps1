param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$FlowArgs
)

$ErrorActionPreference = "Stop"
$EngineDir = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ConfigFile = Join-Path $EngineDir "config.yaml"

$Cfg = @{ port = 8080; projects_dir = "../projects" }
if (Test-Path $ConfigFile) {
    Get-Content $ConfigFile | ForEach-Object {
        if ($_ -match '^\s*([a-zA-Z0-9_]+)\s*:\s*(.+?)\s*$') {
            $Cfg[$Matches[1]] = $Matches[2].Trim('"', "'")
        }
    }
}

$ProjectsDir = if ($env:ANALYTICS_PROJECTS_DIR) { $env:ANALYTICS_PROJECTS_DIR } else { Join-Path $EngineDir $Cfg["projects_dir"] }
if (-not (Test-Path $ProjectsDir)) { New-Item -ItemType Directory -Force -Path $ProjectsDir | Out-Null }
$ProjectsDir = (Resolve-Path $ProjectsDir).Path
$SolrUrl = if ($env:ANALYTICS_SOLR_URL) { $env:ANALYTICS_SOLR_URL } else { "http://localhost:$($Cfg['port'])/solr" }
$FlowJar = Join-Path $EngineDir "app\analytics-flow.jar"

$env:ANALYTICS_PROJECTS_DIR = $ProjectsDir
$env:ANALYTICS_SOLR_URL = $SolrUrl
$env:ANALYTICS_DRIVERS_DIR = Join-Path $EngineDir "app\drivers"

& java -Xmx1g -jar $FlowJar @FlowArgs
exit $LASTEXITCODE
