#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENGINE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CONFIG_FILE="$ENGINE_DIR/config.yaml"
PORT="${1:-}"

if [[ -z "$PORT" && -f "$CONFIG_FILE" ]]; then
  PORT=$(grep -E '^\s*port\s*:' "$CONFIG_FILE" | head -n1 | sed 's/.*:\s*//' | tr -d "\"' \r" || true)
fi
PORT="${PORT:-8080}"

"$ENGINE_DIR/solr/bin/solr" stop -p "$PORT"
