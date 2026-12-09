# FacetDash

A fast, lightweight, **copy-and-move** faceted search and analytics workbench — **powered by Apache Solr** and a **zero-build web UI**.

Ingest data from **CSV, JSONL, or SQL databases (JDBC)**, declare dashboards in **YAML**, and explore millions of rows with multi-select filtering, real-time aggregations (`SUM`, `AVG`, `P95`, `HLL`, `% of total`), interactive charts, 2D heatmaps, and an **in-browser live YAML editor** — **requiring only JDK 21**.

![FacetDash — Filtered view with Quick Views, KPI share badges, and interactive charts](docs/images/sales-explorer.png)

## Contents
- [Why It's Simple](#why-its-simple)
- [Quick Start (2 Minutes)](#quick-start-2-minutes)
- [Portable Two-Folder Architecture](#portable-two-folder-architecture)
- [Interactive Exploration & Live YAML Editing](#interactive-exploration--live-yaml-editing)
- [Loading Your Own Data (CSV, JSONL, or SQL / JDBC)](#loading-your-own-data-csv-jsonl-or-sql--jdbc)
- [Reference (CLI, Expressions, Security)](#reference)

---

## Why It's Simple

- **JDK 21 only** — zero Docker, zero Python, zero Node.js (even for UI development).
- **Copy-paste portable** — two folders (`engine/` + `projects/`) with strictly relative paths; move between Windows, Linux, and macOS untouched.
- **One lightweight webserver** — Apache Solr 9.11, the offline Explorer UI, and read-only dashboard/mapping configs share one Eclipse Jetty process on port `8080`.
- **Edit live in the browser** — tweak any component, full dashboard, or `flow.yaml` in the built-in YAML editor, preview live, and save straight back to disk.

---

## Quick Start (2 Minutes)

> **Prerequisite:** [JDK 21](https://adoptium.net/) (plus Gradle 8.x if building from source; not required when using `facetdash.zip`).

### 1. Build the portable bundle
```powershell
gradle distBundle
# Optional: package into a ready-to-share zip (~72 MB)
gradle distZip
```

### 2. Start the server
```powershell
# Windows
.\build\dist\facetdash\engine\bin\start.cmd

# Linux / macOS
./build/dist/facetdash/engine/bin/start.sh
```

### 3. Generate demo data & open the Explorer
```powershell
# Fast 100k-row demo (~5 seconds) — or use --rows 5000000 for the full 5M benchmark
.\build\dist\facetdash\engine\bin\flow.cmd generate demo_retail --rows 100000
.\build\dist\facetdash\engine\bin\flow.cmd run demo_retail
```

Open **http://localhost:8080/** *(Solr Admin UI is also at **http://localhost:8080/solr/**)*.

Stop anytime with:
```powershell
.\build\dist\facetdash\engine\bin\stop.cmd   # or ./stop.sh
```

---

## Portable Two-Folder Architecture

Everything splits into **two cleanly separated folders**: upgrade `engine/` without touching user projects, or zip any single `projects/<name>/` folder to share a complete dataset + dashboards.

![FacetDash Portable Two-Folder Architecture](docs/images/architecture.svg)

| Folder | What Lives Here |
| :--- | :--- |
| **`engine/`** | Apache Solr 9.11 slim (with Jetty), `facetdash-flow.jar`, offline UI (`ui/`), shared JDBC drivers (`app/drivers/`), `config.yaml`, and relative `start`/`stop`/`flow` scripts. |
| **`projects/<name>/data/`** | The ingested Solr core (`slot_a`/`slot_b` for zero-downtime swaps + optional `.watermark`). |
| **`projects/<name>/flow/`** | `flow.yaml` ingestion & field mapping config, optional source files (`sources/`), project-local JDBC drivers (`drivers/`), and optional compiled Java transforms. |
| **`projects/<name>/dashboards/`** | Hot-reloaded `.yaml` / `.json` front-end dashboard definitions (add as many views per project as you want). |

Adjust default port (`8080`), JVM heap (`3g`), default `currency` (`USD`, `EUR`, `GBP`, etc.) / `locale`, or relative `projects/` location in `engine/config.yaml`.

---

## Interactive Exploration & Live YAML Editing

### Guided Navigation, Rollups & Visuals
- **Guided Navigation**: Multi-select OR/AND facets, drill-down hierarchies, custom `Min`/`Max` numeric and `From`/`To` date pickers, inline metric bars, `By $` / `By #` sort toggle, facet search, `"Show more"`, and one-click **Quick View presets & local bookmarks** (`+ Pin View`).
- **Real-Time Analytics**: KPI cards with automatic **`% of total`** share badges when filtered, dynamic entity **Rollups** (collapse orders → SKUs), click-to-filter charts (`line`, `bar`, `horizontal_bar`, `pie`, `donut`, `stacked_bar`, `stacked_area`), and interactive **2D Pivot Cross-Tab heatmaps** with metric switchers.
- **Search & Export**: Prefix/refinement **typeahead**, YAML synonym curation (`curation.synonyms`), `<mark>` highlighting, **Record Inspector** modal, URL-synced bookmarkable state, and **one-click CSV export** directly from Solr.

![SKU Rollup, Donut Chart, Horizontal Bar, and 2D Heatmap Matrix](docs/images/brand-deep-dive.png)

![Stacked Time-Series Chart and Cross-Tab Matrix](docs/images/stacked-chart.png)

### Live In-Browser YAML Editor
Click the **pencil icon** on any component (KPIs, facet, chart, pivot, or table), or open **Dashboard YAML** / **Dataset YAML** from the top-right `⋮` menu:

![Interactive YAML Editor with Schema Field Picker and Quick Add](docs/images/yaml-editor.png)

- **Schema Field Picker**: Auto-discovers all indexed fields from Solr (`/admin/luke`) as color-coded clickable chips that insert right at your cursor.
- **`+ Facet` / `+ Chart` / `+ Pivot`**: Available in **Dashboard YAML** to generate ready-to-edit YAML templates pre-wired to your project's fields.
- **Auto-Apply on Close, Download, or Save to File**: Edits apply live automatically when closing the drawer (`Esc`, backdrop click, or `Ctrl+Enter`), or click **`Discard`** to cancel. In **Dashboard YAML** and **Dataset YAML**, use **`Reset`**, **`Download YAML`**, or **`Save to File`** directly back to disk (Chrome/Edge File System Access API).
- **Dataset Mapping (`flow.yaml`)**: Inspect, validate, and save `projects/<name>/flow/flow.yaml` from the same drawer while raw `sources/` and `data/` stay blocked (`403`) over HTTP.

---

## Loading Your Own Data (CSV, JSONL, or SQL / JDBC)

### 4-Step Project Workflow
```powershell
# 1. Scaffold projects/my_project/{data,flow,dashboards}
.\build\dist\facetdash\engine\bin\flow.cmd init my_project

# 2. Configure projects/my_project/flow/flow.yaml (CSV, JSONL, or JDBC — see below)
# 3. Validate config, headers/query, transforms, and dashboards
.\build\dist\facetdash\engine\bin\flow.cmd validate my_project

# 4. Stream-ingest into Solr (supports zero-downtime mode: swap)
.\build\dist\facetdash\engine\bin\flow.cmd run my_project
```

### Choose a Source Block in `flow/flow.yaml`

#### Option A: CSV Files (Single File or Glob)
```yaml
mode: swap                    # "swap" (zero-downtime), "replace", or "upsert"
filter: "long(qty) > 0"
csv:
  file: "sources/*.csv"
  delimiter: ","
mapping:
  id: "${order_id}"
  rollup_id: "${product_id}"
  dim_brand: "${brand}"
  hier_category: "hierarchy(category, subcategory)"
  txt_title: "${product_name}"
  num_revenue: "double(unit_price) * long(qty)"
  dt_order_date: "isoDate(order_date, 'yyyy-MM-dd')"
```

#### Option B: JSONL / NDJSON (Supports Nested Dot Paths)
```yaml
mode: swap
skip_bad_rows: true
jsonl:
  file: "sources/*.jsonl"
mapping:
  id: "${id}"
  dim_brand: "${item.brand}"
  hier_category: "hierarchy(item.cat, item.sub)"
  txt_title: "${item.title}"
  num_revenue: "double(price) * long(qty)"
```

#### Option C: SQL Database via JDBC (with Incremental Watermark Sync)
Drop your database's JDBC driver `.jar` (PostgreSQL, MySQL, Oracle, SQL Server, DuckDB, SQLite) into `engine/app/drivers/` (shared) or `projects/<name>/flow/drivers/` (per-project) — drivers are loaded dynamically with no rebuild:

```yaml
mode: upsert                  # use "swap" for full rebuilds, "upsert" + watermark for incremental sync
batch_size: 5000
threads: 6
jdbc:
  url: "jdbc:postgresql://localhost:5432/retail"
  user: "${env:DB_USER}"
  password: "${env:DB_PASS}"
  fetch_size: 5000
  watermark_column: "updated_at"        # persisted in data/.watermark after commit
  watermark_initial: "2025-01-01"
  query: |
    SELECT o.order_id, o.sku, p.brand, p.category, p.subcategory, p.title,
           o.unit_price, o.quantity, o.order_date, o.updated_at
    FROM orders o
    JOIN products p ON o.sku = p.sku
    WHERE o.updated_at > :watermark
mapping:
  id: "${order_id}"
  rollup_id: "${sku}"
  dim_brand: "${brand}"
  hier_category: "hierarchy(category, subcategory)"
  txt_title: "${title}"
  num_revenue: "double(unit_price) * long(quantity)"
  dt_order_date: "isoDate(order_date, 'yyyy-MM-dd')"
```

### Field Naming Convention (Zero Manual Schema Edits)
Prefix output fields in `mapping:` and Solr automatically indexes them with off-heap `docValues`:

| Prefix | Solr Type | Purpose |
| :--- | :--- | :--- |
| `id` | `string` | Unique document key *(required)* |
| `rollup_id` | `string` | Dynamic entity grouping key (e.g., collapse orders by SKU) |
| `dim_*` | `string` (multi) | Facet dimensions (`dim_brand`, `dim_region`, `dim_channel`) |
| `hier_*` | `string` (multi) | Drill-down taxonomies generated by `hierarchy(a, b, c)` |
| `num_*` / `int_*` | `pdouble` / `plong` | Numeric measures (`sum`, `avg`, `min`, `max`, `percentile`, ranges) |
| `dt_*` | `pdate` | ISO UTC timestamps for date pickers & time-series charts |
| `bool_*` | `boolean` | Boolean flags via `bool(col)` |
| `txt_*` | `text_general` | Full-text searchable fields with `<mark>` highlighting |

---

## Reference

<details>
<summary><strong>CLI Commands (<code>engine/bin/flow.cmd</code> or <code>flow.sh</code>)</strong></summary>

| Command | Description |
| :--- | :--- |
| `flow init <project>` | Create a new swap-ready project (`data/slot_a`, `flow/`, `dashboards/`) |
| `flow validate <project>` | Validate `flow.yaml`, source files/JDBC config, expressions, transform script, and all dashboards |
| `flow run <project>` | Stream-ingest CSV, JSONL, or JDBC SQL into Solr (`swap`, `replace`, or `upsert`) |
| `flow stats <project>` | Show live Solr doc count, disk size, segment count, and dashboards |
| `flow optimize <project> [--segments 4]` | Merge Lucene segments to shrink index footprint after a bulk load |
| `flow generate <project> [--rows N]` | Generate a deterministic synthetic retail CSV for testing/benchmarking |
| `flow bench <project> [--iterations 25]` | Run faceted analytics latency benchmark (cold, p50, p95, QTime) |

</details>

<details>
<summary><strong><code>flow.yaml</code> Expressions, Filters &amp; Compiled Java Transforms</strong></summary>

- **Mapping functions**: `${col}`, `${0}` (headerless CSV), `double()`, `long()`, `bool()`, `isoDate(col, 'yyyy-MM-dd')`, `hierarchy(a, b, c)`, `split(col, ';')`, `lower()`, `upper()`, `trim()`, `coalesce(a, 'fallback')`, `concat(...)`, `replace(col, old, new)`, `round(expr, 2)`, `abs(expr)`, and precedence-aware arithmetic (`+ - * /` with parentheses).
- **Row filter**: `filter: "long(qty) > 0 && double(price) >= 10"` (supports `&&`, `||`, `==`, `!=`, `>`, `>=`, `<`, `<=`).
- **Environment variables**: `${env:VAR}` or `${env:VAR:-default}` in `jdbc.url`, `jdbc.user`, and `jdbc.password`.
- **Custom JVM transform hook**: Set `transform_script: "MyTransform.java"` (under `csv:`, `jsonl:`, or `jdbc:`) implementing `com.facetdash.flow.RowTransform`. Compiled in-memory by the host JDK 21 `javac` with zero extra dependencies and native JIT speed.

</details>

<details>
<summary><strong>Dashboard YAML Quick Reference (<code>dashboards/*.yaml</code>)</strong></summary>

- **Currency & locale**: Set top-level `currency: EUR` (any ISO 4217 code such as `EUR`, `USD`, `GBP`) and optional `locale: nl-NL` in a dashboard YAML, or set a global default in `engine/config.yaml`.
- **`kpis`**: `expr` (`count()`, `sum()`, `avg()`, `min()`, `max()`, `percentile(f, 95)`, `distinct(f)` / `count_distinct(f)` / `hll(f)`, `exact_distinct(f)`) or `derived` (`sum(num_profit) / sum(num_revenue)`). Formats: `integer`, `number`, `currency`, `percent`, `date`.
- **`presets`**: Quick-view filter buttons (`{ id, label, q?, filters?, hierFilter?, rangeFilters?, rollup?, sort? }`).
- **`curation`**: Declarative `synonyms` (`anc: "noise cancelling"`), `default_filters`, `boost_queries`, and `pin_ids`.
- **`facets`**: `type: terms | hierarchy | range | date_range`, `multi_select: OR | AND`, `metric`, `sort_by: metric_desc | count_desc`, `searchable: true`, `limit`.
- **`charts`**: `type: line | bar | horizontal_bar | pie | donut | stacked_bar | stacked_area`, optional `stack_by: { field, limit }`, optional `exclude_self: true`. Insert `- type: newline` between chart entries to force a new row.
- **`pivots`**: 2D cross-tab heatmap matrices (`rows`, `cols`, `metrics` switcher).
- **`records_table`**: `page_size`, `default_sort`, and `columns` (also drives **Export CSV** columns).

</details>

<details>
<summary><strong>Optional Read-Only Security (Shared Networks)</strong></summary>

By default the serverless SPA talks directly to `/solr` on localhost (ideal for desktop / trusted internal use). For shared networks, copy `engine/runtime/security.json.example` to `engine/runtime/security.json` and update the admin credential hash to allow anonymous read-only `/query` + core listing while requiring authentication for `/update` and admin mutations.

</details>

---

*FacetDash is an independent open-source project powered by Apache Solr. Apache, Apache Solr, and Apache ECharts are trademarks of the Apache Software Foundation.*
