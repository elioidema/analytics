# Open-Source Endeca-Like Analytics Engine (Pure JVM + Apache Solr)

A fast, lightweight, easily movable Endeca-style faceted search & analytics engine built with:
- **Apache Solr 9.11.0 (Slim)** on its bundled **Eclipse Jetty** webserver (single JVM, single port `8080`)
- **Zero-Build Offline ESM SPA** (`Preact + HTM`, `Apache ECharts`, `js-yaml`) served directly from Jetty at `/` — no Node.js, no custom backend server, no CORS
- **Kotlin 21 + Gradle CLI (`analytics-flow.jar`)** for high-speed streaming CSV ingestion (`FastCSV`) and benchmarking

**Host requirement for the assembled bundle:** **JDK 21 only** (runs unchanged on Windows, Linux, and macOS).

## Portable Folder Layout

```text
analytics-suite/
├── engine/                 # Software & all dependencies (movable independently)
│   ├── bin/                # start/stop/flow scripts (.ps1 and .sh)
│   ├── solr/               # Vendored Apache Solr 9.11.0 slim + Jetty contexts
│   ├── runtime/            # solr.xml (coreRootDirectory -> ../projects) & endeca_default configset
│   ├── app/                # analytics-flow.jar
│   ├── ui/                 # Zero-build offline ESM SPA
│   └── config.yaml         # Default port (8080), heap (3g), relative projects_dir (../projects)
└── projects/               # Single folder holding ALL user projects
    └── demo_retail/
        ├── data/           # Ingested Solr core (core.properties + index/)
        ├── flow/           # Ingestion scripts & flow.yaml (+ optional CSV sources)
        └── dashboards/     # Hot-reloaded JSON/YAML front-end definitions
```

## Build & Run

```powershell
# 1. Build the portable bundle (and optional zip archive)
gradle distBundle
# Optional: gradle distZip

# 2. Start unified Jetty (Solr + Explorer UI on http://localhost:8080/)
.\build\dist\analytics-suite\engine\bin\start.cmd

# 3. Generate a 5M-row synthetic retail CSV and ingest it
.\build\dist\analytics-suite\engine\bin\flow.cmd generate demo_retail --rows 5000000
.\build\dist\analytics-suite\engine\bin\flow.cmd run demo_retail

# 4. Run the Endeca faceted analytics benchmark
.\build\dist\analytics-suite\engine\bin\flow.cmd bench demo_retail

# 5. Stop the engine
.\build\dist\analytics-suite\engine\bin\stop.cmd
```

Open **http://localhost:8080/** for the Analytics Explorer UI (and **http://localhost:8080/solr/** for the Solr Admin UI).

## Creating & Managing User Projects

```powershell
# Initialize a new swap-ready project (data/slot_a, flow/, dashboards/)
.\build\dist\analytics-suite\engine\bin\flow.cmd init my_project

# Validate flow.yaml, CSV headers, transform script, and dashboard specs
.\build\dist\analytics-suite\engine\bin\flow.cmd validate my_project

# Show live Solr core stats (docs, size, segments, dashboards)
.\build\dist\analytics-suite\engine\bin\flow.cmd stats demo_retail

# Merge Lucene segments to shrink disk footprint after a bulk load
.\build\dist\analytics-suite\engine\bin\flow.cmd optimize demo_retail --segments 4
```

### Supported `flow/flow.yaml` Capabilities
- **Modes**: `swap` (zero-downtime `slot_a` ↔ `slot_b` atomic Solr CoreAdmin `SWAP`), `replace`, or `upsert`
- **Multi-file CSV Globs & Headerless CSV**: e.g. `file: "sources/*.csv"`, `has_header: false` (`${0}`, `${1}`)
- **Pre-Compiled Mapping Expressions**: `${col}`, `double()`, `long()`, `bool()`, `isoDate()`, `hierarchy()`, `split()`, `lower()`, `upper()`, `trim()`, `coalesce()`, `concat()`, `replace()`, `round()`, `abs()`, and precedence-aware arithmetic (`+`, `-`, `*`, `/`)
- **Row Filtering & Resilience**: `filter: "long(qty) > 0 && double(price) >= 10"`, `skip_bad_rows: true`, `optimize_segments: 4`
- **Custom Transform Hook**: Optional `transform_script: "MyTransform.java"` implementing `com.analytics.flow.RowTransform` (compiled in-memory via host JDK 21 `javac`, zero extra dependencies, native JIT speed)

### Declarative Dashboards (`dashboards/*.yaml|json`)
- **Guided Navigation**: Multi-select OR/AND facets, depth-encoded hierarchies, numeric/date ranges, per-facet metric vs. count sorting, debounced facet value search, and "Show more" pagination
- **Analytics & Visuals**: KPI strip (`count`, `sum`, `avg`, `min`, `max`, `percentile`, `hll`, derived ratios), interactive click-to-filter Apache ECharts (`line`, `bar`, `horizontal_bar`, `pie`, `donut`), **2D Pivot/Cross-Tab heatmap matrices** (`pivots:`), dynamic SKU/entity **Rollups**, Record Detail Inspector modal, **Typeahead** refinement/record autocomplete, `<mark>` search highlighting, **one-click native Solr CSV export**, declarative **`curation:`** rules (`synonyms`, `default_filters`, `boost_queries`, `pin_ids`), and **URL-synced bookmarkable navigation state** (Back/Forward friendly)
- **Optional Read-Only Security**: See `engine/runtime/security.json.example` for restricting shared-network browser access to read-only `/query` while requiring admin auth for `/update`
