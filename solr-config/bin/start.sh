#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENGINE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CONFIG_FILE="$ENGINE_DIR/config.yaml"

PORT="${PORT:-8080}"
HEAP="${HEAP:-3g}"
REL_PROJECTS="../projects"

if [[ -f "$CONFIG_FILE" ]]; then
  CFG_PORT=$(grep -E '^\s*port\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
  CFG_HEAP=$(grep -E '^\s*heap\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
  CFG_PROJ=$(grep -E '^\s*projects_dir\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
  [[ -n "$CFG_PORT" ]] && PORT="$CFG_PORT"
  [[ -n "$CFG_HEAP" ]] && HEAP="$CFG_HEAP"
  [[ -n "$CFG_PROJ" ]] && REL_PROJECTS="$CFG_PROJ"
fi

PROJECTS_DIR="${FACETDASH_PROJECTS_DIR:-$ENGINE_DIR/$REL_PROJECTS}"
mkdir -p "$PROJECTS_DIR"
PROJECTS_DIR="$(cd "$PROJECTS_DIR" && pwd)"
UI_DIR="$ENGINE_DIR/ui"
RUNTIME_DIR="$ENGINE_DIR/runtime"

export SOLR_LOGS_DIR="$RUNTIME_DIR/pids"
export SOLR_SECURITY_MANAGER_ENABLED="${SOLR_SECURITY_MANAGER_ENABLED:-false}"
JAVA_OPTS="-Dfacetdash.engine.dir=$ENGINE_DIR -Dfacetdash.projects.dir=$PROJECTS_DIR -Dfacetdash.ui.dir=$UI_DIR"

echo "== Starting FacetDash (Apache Solr + Zero-Build Explorer UI) =="
echo "   Engine:   $ENGINE_DIR"
echo "   Projects: $PROJECTS_DIR"
echo "   URL:      http://localhost:$PORT/"
echo "   Solr UI:  http://localhost:$PORT/solr/"

"$ENGINE_DIR/solr/bin/solr" start -p "$PORT" -m "$HEAP" -s "$RUNTIME_DIR" -a "$JAVA_OPTS"
echo "== Ready! Open http://localhost:$PORT/ in your browser =="
