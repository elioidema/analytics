import { html, render, useState, useEffect, useCallback } from "../vendor/htm-preact.mjs";
import { listProjects, listDashboards, loadDashboard } from "./discovery.js";
import { createInitialState, compileSolrQuery, parseSolrResponse } from "./solr-compiler.js";
import { formatValue } from "./metrics.js";
import { ChartCard } from "./components/ChartCard.js";

function App() {
  const [projects, setProjects] = useState([]);
  const [project, setProject] = useState("");
  const [dashboards, setDashboards] = useState([]);
  const [dashFile, setDashFile] = useState("");
  const [dashboard, setDashboard] = useState(null);
  const [navState, setNavState] = useState(null);
  const [searchDraft, setSearchDraft] = useState("");
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [roundTripMs, setRoundTripMs] = useState(0);
  const [lastPayload, setLastPayload] = useState(null);
  const [showDiag, setShowDiag] = useState(false);

  // 1. Discover projects from Solr cores on startup
  useEffect(() => {
    listProjects()
      .then((list) => {
        setProjects(list);
        if (list.length > 0) setProject(list[0].name);
      })
      .catch((e) => setError(e.message));
  }, []);

  // 2. Discover dashboards whenever project changes
  useEffect(() => {
    if (!project) return;
    setError(null);
    listDashboards(project)
      .then((files) => {
        setDashboards(files);
        setDashFile(files[0] || "");
      })
      .catch((e) => setError(e.message));
  }, [project]);

  // 3. Load dashboard YAML/JSON when selected
  useEffect(() => {
    if (!project || !dashFile) return;
    setError(null);
    loadDashboard(project, dashFile)
      .then((spec) => {
        setDashboard(spec);
        const init = createInitialState(spec);
        setNavState(init);
        setSearchDraft("");
      })
      .catch((e) => setError(e.message));
  }, [project, dashFile]);

  // 4. Execute Solr JSON Facet query whenever dashboard or navState changes
  useEffect(() => {
    if (!project || !dashboard || !navState) return;
    const controller = new AbortController();
    const { solrPayload, derivedMap } = compileSolrQuery(dashboard, navState);
    setLastPayload(solrPayload);
    setLoading(true);
    setError(null);

    const t0 = performance.now();
    fetch(`/solr/${encodeURIComponent(project)}/query`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(solrPayload),
      signal: controller.signal,
    })
      .then(async (resp) => {
        if (!resp.ok) {
          const txt = await resp.text();
          throw new Error(`Solr query error (${resp.status}): ${txt.slice(0, 260)}`);
        }
        return resp.json();
      })
      .then((raw) => {
        if (controller.signal.aborted) return;
        setRoundTripMs(Math.round(performance.now() - t0));
        setResult(parseSolrResponse(dashboard, raw, derivedMap));
      })
      .catch((e) => {
        if (e.name !== "AbortError" && !controller.signal.aborted) setError(e.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });

    return () => controller.abort();
  }, [project, dashboard, navState]);

  const toggleTerm = useCallback((field, val) => {
    setNavState((prev) => {
      const current = prev.filters[field] || [];
      const nextVals = current.includes(val)
        ? current.filter((v) => v !== val)
        : [...current, val];
      const nextFilters = { ...prev.filters };
      if (nextVals.length === 0) delete nextFilters[field];
      else nextFilters[field] = nextVals;
      return { ...prev, filters: nextFilters, page: 0 };
    });
  }, []);

  const setHierarchy = useCallback((field, pathVal) => {
    setNavState((prev) => {
      const nextHier = { ...prev.hierFilter };
      if (!pathVal) delete nextHier[field];
      else nextHier[field] = pathVal;
      return { ...prev, hierFilter: nextHier, page: 0 };
    });
  }, []);

  const toggleRange = useCallback((field, start, end, label) => {
    setNavState((prev) => {
      const nextRanges = { ...prev.rangeFilters };
      if (nextRanges[field]?.start === start && nextRanges[field]?.end === end) {
        delete nextRanges[field];
      } else {
        nextRanges[field] = { start, end, label };
      }
      return { ...prev, rangeFilters: nextRanges, page: 0 };
    });
  }, []);

  const handleChartClick = useCallback((chartDef, bucket) => {
    const cf = chartDef.facet;
    if (!cf) return;
    if (cf.type === "terms") {
      toggleTerm(cf.field, String(bucket.val));
    } else if (cf.type === "date_range") {
      const startIso = String(bucket.val);
      const d = new Date(startIso);
      d.setUTCMonth(d.getUTCMonth() + 1);
      toggleRange(cf.field, startIso, d.toISOString(), bucket.label);
    }
  }, [toggleTerm, toggleRange]);

  const handleSearchSubmit = (e) => {
    e.preventDefault();
    setNavState((prev) => ({ ...prev, q: searchDraft, page: 0 }));
  };

  const clearAll = () => {
    if (!dashboard) return;
    setSearchDraft("");
    setNavState(createInitialState(dashboard));
  };

  const toggleSort = (field) => {
    setNavState((prev) => {
      const cur = prev.sort || "";
      const nextSort = cur === `${field} desc` ? `${field} asc` : `${field} desc`;
      return { ...prev, sort: nextSort, page: 0 };
    });
  };

  const hasFilters = navState && (
    Boolean(navState.q) ||
    Object.keys(navState.filters).length > 0 ||
    Object.keys(navState.hierFilter).length > 0 ||
    Object.keys(navState.rangeFilters).length > 0
  );

  const pageSize = dashboard?.records_table?.page_size || 25;
  const totalPages = result ? Math.max(1, Math.ceil(result.numFound / pageSize)) : 1;

  return html`
    <div>
      <header class="topbar">
        <div class="brand">
          <span class="brand-dot"></span>
          <span>Analytics Engine</span>
        </div>

        <select value=${project} onChange=${(e) => setProject(e.target.value)} title="User Project">
          ${projects.map((p) => html`
            <option value=${p.name}>${p.name} (${p.numDocs.toLocaleString()} docs)</option>
          `)}
        </select>

        ${dashboards.length > 0 && html`
          <select value=${dashFile} onChange=${(e) => setDashFile(e.target.value)} title="Dashboard Definition">
            ${dashboards.map((f) => html`<option value=${f}>${f}</option>`)}
          </select>
        `}

        <form class="search-form" onSubmit=${handleSearchSubmit}>
          <input
            class="search-input"
            type="text"
            value=${searchDraft}
            onInput=${(e) => setSearchDraft(e.target.value)}
            placeholder=${dashboard?.default_search?.placeholder || "Search..."}
          />
          <button type="submit" class="btn btn-primary">Search</button>
        </form>

        ${dashboard?.default_rollup && html`
          <button
            class="btn btn-dark ${navState?.rollup ? "active" : ""}"
            onClick=${() => setNavState((prev) => ({ ...prev, rollup: !prev.rollup, page: 0 }))}
          >
            ${dashboard.default_rollup.label || "Rollup"}
          </button>
        `}

        ${result && html`
          <span class="timing-pill" onClick=${() => setShowDiag((v) => !v)} title="Click to toggle Solr Query Diagnostics">
            Solr ${result.qTime}ms · Total ${roundTripMs}ms
          </span>
        `}
      </header>

      <div class="workspace ${loading ? "loading-dim" : ""}">
        <!-- Left Guided Navigation Sidebar -->
        <aside class="sidebar">
          ${(result?.facets || []).map(({ def, buckets, maxMetric }) => {
            const activeHier = navState?.hierFilter?.[def.field];
            const hierCrumbs = activeHier ? activeHier.slice(activeHier.indexOf("/") + 1).split("/") : [];

            return html`
              <div class="facet-card" key=${def.field}>
                <div class="facet-header">
                  <span>${def.label}</span>
                  <span class="facet-badge">
                    ${def.type === "hierarchy" ? "Hierarchy" : def.multi_select === "OR" ? "Multi-OR" : def.type}
                  </span>
                </div>

                ${def.type === "hierarchy" && hierCrumbs.length > 0 && html`
                  <div class="hier-trail">
                    <span class="hier-crumb" onClick=${() => setHierarchy(def.field, null)}>All</span>
                    ${hierCrumbs.map((seg, idx) => {
                      const targetPath = `${idx}/${hierCrumbs.slice(0, idx + 1).join("/")}`;
                      return html`
                        <span>›</span>
                        <span class="hier-crumb" onClick=${() => setHierarchy(def.field, targetPath)}>${seg}</span>
                      `;
                    })}
                  </div>
                `}

                ${def.searchable && html`
                  <input
                    class="facet-search"
                    type="text"
                    placeholder="Filter ${def.label.toLowerCase()}..."
                    value=${navState?.facetSearch?.[def.field] || ""}
                    onInput=${(e) => {
                      const v = e.target.value;
                      setNavState((prev) => ({
                        ...prev,
                        facetSearch: { ...prev.facetSearch, [def.field]: v },
                      }));
                    }}
                  />
                `}

                <ul class="facet-list">
                  ${buckets.length === 0 && html`
                    <li style="padding:6px 8px; color:#94a3b8; font-size:12px;">No further refinements</li>
                  `}
                  ${buckets.map((b) => {
                    const isSelected = def.type === "range"
                      ? navState?.rangeFilters?.[def.field]?.start === b.val
                      : (navState?.filters?.[def.field] || []).includes(String(b.val));
                    const barPct = maxMetric > 0
                      ? Math.round((Number(b.metricVal ?? b.count) / maxMetric) * 100)
                      : 0;

                    const onClick = () => {
                      if (def.type === "hierarchy") {
                        setHierarchy(def.field, String(b.val));
                      } else if (def.type === "range") {
                        toggleRange(def.field, b.val, Number(b.val) + Number(def.gap ?? 500), b.label);
                      } else {
                        toggleTerm(def.field, String(b.val));
                      }
                    };

                    return html`
                      <li class="facet-item ${isSelected ? "selected" : ""}" onClick=${onClick}>
                        <div class="facet-bar" style="width:${barPct}%"></div>
                        <div class="facet-item-left">
                          ${def.type !== "hierarchy" && html`
                            <input type="checkbox" checked=${isSelected} readOnly style="pointer-events:none" />
                          `}
                          <span class="facet-label" title=${b.label}>${b.label}</span>
                        </div>
                        <div class="facet-item-right">
                          ${b.metricVal !== null && html`
                            <span class="facet-metric">${formatValue(b.metricVal, "currency")}</span>
                          `}
                          <span>${b.count.toLocaleString()}</span>
                        </div>
                      </li>
                    `;
                  })}
                </ul>
              </div>
            `;
          })}
        </aside>

        <!-- Main Analytics Canvas -->
        <main class="main-col">
          ${error && html`<div class="error-banner">${error}</div>`}

          ${showDiag && lastPayload && html`
            <div class="card">
              <div class="card-header">
                <span>Solr JSON Facet Request Diagnostics (POST /solr/${project}/query)</span>
                <button class="btn" onClick=${() => setShowDiag(false)}>Close</button>
              </div>
              <pre class="diag-pre">${JSON.stringify(lastPayload, null, 2)}</pre>
            </div>
          `}

          ${hasFilters && html`
            <div class="breadcrumbs">
              <strong style="font-size:12px; color:#475569;">Active Refinements:</strong>
              ${navState.q && html`
                <span class="chip">
                  Search: "${navState.q}"
                  <button onClick=${() => { setSearchDraft(""); setNavState((p) => ({ ...p, q: "", page: 0 })); }}>×</button>
                </span>
              `}
              ${Object.entries(navState.hierFilter).map(([field, val]) => html`
                <span class="chip">
                  ${field}: ${val.slice(val.indexOf("/") + 1)}
                  <button onClick=${() => setHierarchy(field, null)}>×</button>
                </span>
              `)}
              ${Object.entries(navState.filters).flatMap(([field, vals]) =>
                vals.map((v) => html`
                  <span class="chip">
                    ${field}: ${v}
                    <button onClick=${() => toggleTerm(field, v)}>×</button>
                  </span>
                `)
              )}
              ${Object.entries(navState.rangeFilters).map(([field, r]) => html`
                <span class="chip">
                  ${field}: ${r.label}
                  <button onClick=${() => toggleRange(field, r.start, r.end, r.label)}>×</button>
                </span>
              `)}
              <button class="btn" style="margin-left:auto;" onClick=${clearAll}>Clear All</button>
            </div>
          `}

          <!-- KPI Strip -->
          ${result?.kpis?.length > 0 && html`
            <section class="kpi-grid">
              ${result.kpis.map((k) => html`
                <div class="kpi-card" key=${k.id}>
                  <div class="kpi-label">${k.label}</div>
                  <div class="kpi-value">${formatValue(k.value, k.format)}</div>
                </div>
              `)}
            </section>
          `}

          <!-- Charts -->
          ${result?.charts?.length > 0 && html`
            <section class="chart-grid">
              ${result.charts.map((ch) => html`
                <${ChartCard} key=${ch.def.id} chart=${ch} onBucketClick=${handleChartClick} />
              `)}
            </section>
          `}

          <!-- Records Table -->
          ${result && dashboard?.records_table && html`
            <section class="card">
              <div class="card-header">
                <span>
                  ${`${navState?.rollup ? "Rolled-Up Entities" : "Matching Records"} (${result.numFound.toLocaleString()})`}
                </span>
                <span style="font-size:12px; color:#64748b; font-weight:400;">
                  Sort: ${navState.sort}
                </span>
              </div>
              <div class="table-wrap">
                <table>
                  <thead>
                    <tr>
                      ${(dashboard.records_table.columns || []).map((col) => html`
                        <th onClick=${() => toggleSort(col.field)}>
                          ${col.label}
                          ${navState.sort === `${col.field} desc` ? " ▼" : navState.sort === `${col.field} asc` ? " ▲" : ""}
                        </th>
                      `)}
                    </tr>
                  </thead>
                  <tbody>
                    ${result.docs.map((doc) => html`
                      <tr key=${doc.id}>
                        ${(dashboard.records_table.columns || []).map((col) => {
                          const rawVal = Array.isArray(doc[col.field]) ? doc[col.field].join(", ") : doc[col.field];
                          const isNumeric = col.format === "currency" || col.format === "integer" || col.format === "number";
                          return html`
                            <td class=${isNumeric ? "td-num" : "td-text"} title=${rawVal ?? ""}>
                              ${col.format ? formatValue(rawVal, col.format === "currency" ? "currency_full" : col.format) : (rawVal ?? "—")}
                            </td>
                          `;
                        })}
                      </tr>
                    `)}
                  </tbody>
                </table>
              </div>
              <div class="pagination">
                <span>
                  Page ${(navState.page || 0) + 1} of ${totalPages.toLocaleString()}
                </span>
                <div style="display:flex; gap:6px;">
                  <button
                    class="btn"
                    disabled=${(navState.page || 0) <= 0}
                    onClick=${() => setNavState((p) => ({ ...p, page: Math.max(0, p.page - 1) }))}
                  >Previous</button>
                  <button
                    class="btn"
                    disabled=${(navState.page || 0) + 1 >= totalPages}
                    onClick=${() => setNavState((p) => ({ ...p, page: p.page + 1 }))}
                  >Next</button>
                </div>
              </div>
            </section>
          `}
        </main>
      </div>
    </div>
  `;
}

render(html`<${App} />`, document.getElementById("root"));
