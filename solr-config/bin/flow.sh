#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENGINE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CONFIG_FILE="$ENGINE_DIR/config.yaml"

PORT="8080"
REL_PROJECTS="../projects"
if [[ -f "$CONFIG_FILE" ]]; then
  CFG_PORT=$(grep -E '^\s*port\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
  CFG_PROJ=$(grep -E '^\s*projects_dir\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
  [[ -n "$CFG_PORT" ]] && PORT="$CFG_PORT"
  [[ -n "$CFG_PROJ" ]] && REL_PROJECTS="$CFG_PROJ"
fi

PROJECTS_DIR="${ANALYTICS_PROJECTS_DIR:-$ENGINE_DIR/$REL_PROJECTS}"
mkdir -p "$PROJECTS_DIR"
export ANALYTICS_PROJECTS_DIR="$(cd "$PROJECTS_DIR" && pwd)"
export ANALYTICS_SOLR_URL="${ANALYTICS_SOLR_URL:-http://localhost:$PORT/solr}"
export ANALYTICS_DRIVERS_DIR="$ENGINE_DIR/app/drivers"

exec java -Xmx1g -jar "$ENGINE_DIR/app/analytics-flow.jar" "$@"
