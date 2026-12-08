# Analytics Engine

A fast, lightweight, **copy-and-move** faceted search & analytics engine powered by **Apache Solr** and a **zero-build web UI**.

Drop CSV files into a project folder, define a dashboard in YAML, and explore millions of rows with instant multi-select filtering, `SUM`/`AVG`/`P95`/`HLL` aggregations, interactive charts, and 2D cross-tab heatmaps — **using only JDK 21**.

![Analytics Explorer — Retail Sales Overview on 5M rows](docs/images/sales-explorer.png)

## Why It's Simple

- **JDK 21 only** — no Docker, no Python, no Node.js (not even for UI development).
- **Copy-paste portable** — two folders (`engine/` + `projects/`) with strictly relative paths; move between Windows, Linux, and macOS untouched.
- **Single lightweight server** — Apache Solr 9.11 and the offline web UI share one Jetty process on port `8080`.
- **YAML-driven** — configure CSV ingestion in `flow.yaml` and dashboards in `dashboards/*.yaml` with instant browser hot-reload.

---

## Quick Start (2 Minutes)

> **Prerequisite:** [JDK 21](https://adoptium.net/) (plus Gradle 8.x if building from source; not needed when using `analytics-suite.zip`).

### 1. Build the portable bundle
```powershell
gradle distBundle
# Optional: create a ready-to-share zip (~72 MB)
gradle distZip
```

### 2. Start the server
```powershell
# Windows
.\build\dist\analytics-suite\engine\bin\start.cmd

# Linux / macOS
./build/dist/analytics-suite/engine/bin/start.sh
```

### 3. Generate demo data & open the UI
```powershell
# Fast 100k-row demo (~5 seconds) — or use --rows 5000000 for the full 5M benchmark
.\build\dist\analytics-suite\engine\bin\flow.cmd generate demo_retail --rows 100000
.\build\dist\analytics-suite\engine\bin\flow.cmd run demo_retail
```

Open **http://localhost:8080/** in your browser!
*(Solr Admin UI is also available on the same port at **http://localhost:8080/solr/**.)*

To stop the server later:
```powershell
.\build\dist\analytics-suite\engine\bin\stop.cmd
```

---

## Bring Your Own CSV (4 Steps)

Every dataset is a self-contained folder under `projects/<name>/` with three subfolders: **`data/`**, **`flow/`**, and **`dashboards/`**.

### 1. Create a project
```powershell
.\build\dist\analytics-suite\engine\bin\flow.cmd init my_sales
```

### 2. Drop your CSV into `projects/my_sales/flow/sources/` and edit `flow/flow.yaml`
```yaml
mode: swap                    # zero-downtime reload ("swap", "replace", or "upsert")
csv:
  file: "sources/*.csv"
mapping:
  id: "${order_id}"
  dim_brand: "${brand}"
  hier_category: "hierarchy(category, subcategory)"
  txt_title: "${product_name}"
  num_revenue: "double(price) * long(qty)"
  dt_order_date: "isoDate(order_date, 'yyyy-MM-dd')"
```

### 3. Edit `projects/my_sales/dashboards/overview.yaml`
```yaml
id: overview
title: My Sales Explorer
kpis:
  - { id: orders,  label: "Orders",  expr: "count()",          format: integer }
  - { id: revenue, label: "Revenue", expr: "sum(num_revenue)", format: currency }
  - { id: avg_rev, label: "Avg",     expr: "avg(num_revenue)", format: currency }
facets:
  - { field: hier_category, label: "Category", type: hierarchy, metric: "sum(num_revenue)", sort_by: metric_desc }
  - { field: dim_brand,     label: "Brand",    type: terms, multi_select: OR, searchable: true, metric: "sum(num_revenue)", sort_by: metric_desc }
records_table:
  page_size: 25
  columns:
    - { field: txt_title,   label: "Product" }
    - { field: dim_brand,   label: "Brand" }
    - { field: num_revenue, label: "Revenue", format: currency }
```

### 4. Validate & ingest
```powershell
.\build\dist\analytics-suite\engine\bin\flow.cmd validate my_sales
.\build\dist\analytics-suite\engine\bin\flow.cmd run my_sales
```
Refresh **http://localhost:8080/** and pick `my_sales` from the top-left project dropdown.

### Field Naming Convention
No manual schema edits required — prefix fields in `flow.yaml` and Solr automatically applies off-heap `docValues` indexing:

| Prefix | Type | Use For |
| :--- | :--- | :--- |
| `id` | `string` | Unique record ID *(required)* |
| `dim_*` | `string` (multi) | Facet dimensions (`dim_brand`, `dim_region`) |
| `hier_*` | `string` (multi) | Drill-down hierarchies via `hierarchy(a, b, c)` |
| `num_*` / `int_*` | `double` / `long` | Measures (`sum`, `avg`, `min`, `max`, `percentile`, ranges) |
| `dt_*` | `date` | Timestamps for date-range line charts |
| `txt_*` | `text` | Full-text search & `<mark>` highlighting |
| `rollup_id` | `string` | Dynamic entity grouping (e.g., collapse orders by SKU) |

---

## Multi-Dashboard Rollups, Charts & 2D Heatmaps

Add as many `.yaml` or `.json` files to `dashboards/` as you like — they hot-reload automatically.

![Brand Deep Dive — SKU Rollup, Donut Chart, Horizontal Bar, and 2D Heatmap Matrix](docs/images/brand-deep-dive.png)

**Built-in Explorer Capabilities:**
- **Guided Navigation**: Multi-select OR/AND facets, collapsible hierarchies, custom Min/Max numeric & From/To date range pickers, inline metric bars, `By $`/`By #` sorting, facet search, `"Show more"`, and one-click **Quick View presets & local bookmarks**.
- **Analytics & Visuals**: KPI strip (`count`, `sum`, `avg`, `min`, `max`, `percentile`, `hll`, derived ratios, plus automatic **`% of total`** share badges when filtered), click-to-filter charts (`line`, `bar`, `horizontal_bar`, `pie`, `donut`, **`stacked_bar`**, **`stacked_area`**), and **2D Pivot Cross-Tab heatmaps** with metric switchers.
- **Live YAML Editor**: Click **`YAML`** on any component (KPIs, facet, chart, pivot, or table), **`Dashboard YAML`**, or **`Dataset YAML`** (`flow.yaml`) to edit live — includes a clickable **Indexed Fields** schema picker, **`+ Facet` / `+ Chart` / `+ Pivot`** templates, syntax validation, **Download YAML**, and **Save to File** directly to disk (Chrome/Edge).
- **Search & Export**: Autocomplete typeahead, YAML synonym curation (`curation.synonyms`), `<mark>` search highlighting, Record Inspector modal, URL-synced bookmarkable views, and **one-click CSV export**.

---

## Architecture & Portability

![Portable Two-Folder Architecture](docs/images/architecture.svg)

Move the whole `analytics-suite/` directory — or copy a single `projects/<name>/` folder to a colleague's machine — and it starts with zero reconfiguration. Change ports, JVM heap, or the `projects/` path anytime in `engine/config.yaml`.

---

## CLI & Configuration Reference

<details>
<summary><strong>CLI Commands (<code>engine/bin/flow.cmd</code> or <code>flow.sh</code>)</strong></summary>

| Command | Description |
| :--- | :--- |
| `flow init <project>` | Scaffold a swap-ready project (`data/slot_a`, `flow/`, `dashboards/`) |
| `flow validate <project>` | Check `flow.yaml`, CSV headers, expressions, transforms, and dashboards |
| `flow run <project>` | Stream-ingest CSV(s) into Solr (`swap`, `replace`, or `upsert`) |
| `flow stats <project>` | Show live doc count, index size on disk, segments, and dashboards |
| `flow optimize <project> [--segments 4]` | Merge Lucene segments to reduce disk footprint after bulk loads |
| `flow generate <project> [--rows N]` | Generate synthetic retail CSV for testing/benchmarking |
| `flow bench <project> [--iterations 25]` | Run faceted analytics latency benchmark (cold, p50, p95, QTime) |

</details>

<details>
<summary><strong>SQL / JDBC Ingestion &amp; Advanced <code>flow.yaml</code> Options</strong></summary>

Drop any vendor JDBC driver JAR (PostgreSQL, MySQL, Oracle, SQL Server, DuckDB, SQLite) into `engine/app/drivers/` or `projects/<name>/flow/drivers/`, then use a `jdbc:` block instead of `csv:` in `flow.yaml`:

```yaml
mode: swap
batch_size: 5000
threads: 6
jdbc:
  url: "jdbc:postgresql://localhost:5432/retail"
  user: "${env:DB_USER}"
  password: "${env:DB_PASS}"
  fetch_size: 5000
  query: |
    SELECT o.order_id, p.brand, p.category, p.subcategory,
           o.unit_price, o.quantity, o.order_date
    FROM orders o JOIN products p ON o.sku = p.sku
mapping:
  id: "${order_id}"
  dim_brand: "${brand}"
  hier_category: "hierarchy(category, subcategory)"
  num_revenue: "double(unit_price) * long(quantity)"
  dt_order_date: "isoDate(order_date, 'yyyy-MM-dd')"
```

- **Incremental JDBC Watermark Sync**: Set `jdbc.watermark_column: "updated_at"` and `WHERE updated_at > :watermark` with `mode: upsert` — the latest watermark is persisted automatically in `data/.watermark` after each commit.
- **Streaming JSONL / NDJSON**: Use `jsonl: { file: "sources/*.jsonl" }` with dot-notation nested paths (e.g. `${item.brand}`).
- **Zero-downtime updates**: `mode: swap` builds the new index in an inactive slot (`data/slot_a` ↔ `data/slot_b`) and atomically flips it via Solr CoreAdmin `SWAP`.
- **Expressions**: `${col}`, `double()`, `long()`, `bool()`, `isoDate()`, `hierarchy()`, `split()`, `lower()`, `upper()`, `trim()`, `coalesce()`, `concat()`, `replace()`, `round()`, `abs()`, arithmetic (`+ - * /`), and headerless column indices (`${0}`).
- **Filtering & resilience**: `filter: "long(qty) > 0 && double(price) >= 10"`, `skip_bad_rows: true`, `optimize_segments: 4`, `${env:VAR:-default}` interpolation.
- **Custom JVM transform hook**: Set `transform_script: "MyTransform.java"` (under `csv:` or `jdbc:`) implementing `com.analytics.flow.RowTransform` — compiled in-memory by the host JDK 21 `javac` with zero extra JARs and native JIT speed.

</details>

<details>
<summary><strong>Optional Read-Only Security (Shared Networks)</strong></summary>

For shared-network deployments, copy `engine/runtime/security.json.example` to `engine/runtime/security.json` and replace the admin credential hash to allow anonymous read-only `/query` access while requiring authentication for `/update` and admin endpoints.

</details>
