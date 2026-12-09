param(
    [int]$Port = 0,
    [string]$Heap = "",
    [string]$ProjectsDir = "",
    [switch]$Foreground
)

$ErrorActionPreference = "Stop"
$EngineDir = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$ConfigFile = Join-Path $EngineDir "config.yaml"

# Parse simple key: value config.yaml (zero dependencies)
$Cfg = @{ port = 8080; heap = "3g"; projects_dir = "../projects" }
if (Test-Path $ConfigFile) {
    Get-Content $ConfigFile | ForEach-Object {
        if ($_ -match '^\s*([a-zA-Z0-9_]+)\s*:\s*(.+?)\s*$') {
            $Cfg[$Matches[1]] = $Matches[2].Trim('"', "'")
        }
    }
}

if ($Port -eq 0) { $Port = [int]$Cfg["port"] }
if (-not $Heap) { $Heap = $Cfg["heap"] }
if (-not $ProjectsDir) {
    $ProjectsDir = if ($env:FACETDASH_PROJECTS_DIR) { $env:FACETDASH_PROJECTS_DIR } else { Join-Path $EngineDir $Cfg["projects_dir"] }
}
if (-not (Test-Path $ProjectsDir)) { New-Item -ItemType Directory -Force -Path $ProjectsDir | Out-Null }
$ProjectsDir = (Resolve-Path $ProjectsDir).Path
$UiDir = (Resolve-Path (Join-Path $EngineDir "ui")).Path
$RuntimeDir = (Resolve-Path (Join-Path $EngineDir "runtime")).Path
$SolrCmd = Join-Path $EngineDir "solr\bin\solr.cmd"

# Forward slashes avoid Windows backslash escaping issues inside Java system properties / Jetty XML
$EngineProp   = $EngineDir -replace '\\', '/'
$ProjectsProp = $ProjectsDir -replace '\\', '/'
$UiProp       = $UiDir -replace '\\', '/'
$RuntimeProp  = $RuntimeDir -replace '\\', '/'

Write-Host "== Starting FacetDash (Apache Solr + Zero-Build Explorer UI) =="
Write-Host "   Engine:   $EngineDir"
Write-Host "   Projects: $ProjectsDir"
Write-Host "   URL:      http://localhost:$Port/"
Write-Host "   Solr UI:  http://localhost:$Port/solr/"
Write-Host "   Heap:     $Heap"

$JavaOpts = "-Dfacetdash.engine.dir=$EngineProp -Dfacetdash.projects.dir=$ProjectsProp -Dfacetdash.ui.dir=$UiProp"
$env:SOLR_LOGS_DIR = Join-Path $RuntimeDir "pids"
if (-not $env:SOLR_SECURITY_MANAGER_ENABLED) {
    $env:SOLR_SECURITY_MANAGER_ENABLED = "false"
}

if ($Foreground) {
    & $SolrCmd start -f -p $Port -m $Heap -s $RuntimeProp -a $JavaOpts
} else {
    & $SolrCmd start -p $Port -m $Heap -s $RuntimeProp -a $JavaOpts
}
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "== Ready! Open http://localhost:$Port/ in your browser =="
