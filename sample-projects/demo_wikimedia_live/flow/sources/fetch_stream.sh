#!/usr/bin/env bash
# Streams live Wikimedia Recent Changes as JSONL to stdout.
# Pipe into FacetDash:
#   ./projects/demo_wikimedia_live/flow/sources/fetch_stream.sh \
#     | ./engine/bin/flow.sh run demo_wikimedia_live --stdin --stream --flush-ms 2000
set -euo pipefail

curl -sN \
  -H "User-Agent: FacetDash-LiveStream-Demo/0.1 (https://facetda.sh)" \
  -H "Accept: text/event-stream" \
  "https://stream.wikimedia.org/v2/stream/recentchange" \
  | sed -n 's/^data: //p'
