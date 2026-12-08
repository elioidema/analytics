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

## Creating a New User Project

```powershell
.\build\dist\analytics-suite\engine\bin\flow.cmd init my_project
```

This creates `projects/my_project/{data,flow,dashboards}`. Edit `flow/flow.yaml` and `dashboards/overview.yaml`, then run `flow.ps1 run my_project`.
