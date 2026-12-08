import { html, render, useState, useEffect, useCallback, useRef } from "../vendor/htm-preact.mjs";
import { listProjects, listDashboards, loadDashboard, loadFlowYaml, listSchemaFields } from "./discovery.js";
import { readUrlState, writeUrlState } from "./state.js";
import {
  createInitialState,
  compileSolrQuery,
  compileTypeaheadQuery,
  buildCsvExportParams,
  parseSolrResponse,
} from "./solr-compiler.js";
import { formatValue } from "./metrics.js";
import { ChartCard } from "./components/ChartCard.js";
import { PivotCard } from "./components/PivotCard.js";
import { YamlEditorDrawer } from "./components/YamlEditorDrawer.js";

function App() {
  const initialUrl = useRef(readUrlState());
  const pendingUrlNav = useRef(initialUrl.current.nav);
  const initialYamlParam = useRef(new URLSearchParams(window.location.search).get("yaml"));

  const [projects, setProjects] = useState([]);
  const [project, setProject] = useState("");
  const [dashboards, setDashboards] = useState([]);
  const [dashFile, setDashFile] = useState("");
  const [dashboard, setDashboard] = useState(null);
  const [savedDashboard, setSavedDashboard] = useState(null);
  const [isDirty, setIsDirty] = useState(false);
  const [flowYamlText, setFlowYamlText] = useState("");
  const [flowError, setFlowError] = useState(null);
  const [schemaFields, setSchemaFields] = useState([]);
  const [editorTarget, setEditorTarget] = useState(null);
  const [navState, setNavState] = useState(null);
  const [customRanges, setCustomRanges] = useState({});
  const [localBookmarks, setLocalBookmarks] = useState([]);
  const [searchDraft, setSearchDraft] = useState("");
  const [facetSearchDraft, setFacetSearchDraft] = useState({});
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [roundTripMs, setRoundTripMs] = useState(0);
  const [lastPayload, setLastPayload] = useState(null);
  const [showDiag, setShowDiag] = useState(false);
  const [selectedDoc, setSelectedDoc] = useState(null);
  const [suggestions, setSuggestions] = useState(null);
  const [exporting, setExporting] = useState(false);
  const debounceTimers = useRef({});
  const taTimer = useRef(null);

  // 1. Discover projects from Solr cores on startup (honoring ?p= from URL)
  useEffect(() => {
    listProjects()
      .then((list) => {
        setProjects(list);
        const requested = initialUrl.current.project;
        const match = list.find((p) => p.name === requested);
        if (match) setProject(match.name);
        else if (list.length > 0) setProject(list[0].name);
      })
      .catch((e) => setError(e.message));
  }, []);

  // 2. Discover dashboards, flow.yaml, and indexed schema fields whenever project changes
  useEffect(() => {
    if (!project) return;
    setError(null);
    setFlowError(null);
    loadFlowYaml(project)
      .then((txt) => setFlowYamlText(txt))
      .catch((e) => {
        setFlowYamlText("");
        setFlowError(e.message);
      });
    listSchemaFields(project)
      .then((fields) => setSchemaFields(fields))
      .catch(() => setSchemaFields([]));

    listDashboards(project)
      .then((files) => {
        setDashboards(files);
        const requested = initialUrl.current.dashFile;
        if (requested && files.includes(requested)) {
          setDashFile(requested);
          initialUrl.current.dashFile = "";
        } else {
          setDashFile(files[0] || "");
        }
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
        setSavedDashboard(spec);
        setIsDirty(false);
        const restored = pendingUrlNav.current;
        pendingUrlNav.current = null;
        const init = createInitialState(spec, restored);
        setNavState(init);
        setSearchDraft(init.q || "");
        setFacetSearchDraft({});
        setCustomRanges({});
        try {
          const saved = JSON.parse(localStorage.getItem(`facetdash_bookmarks::${project}::${dashFile}`) || "[]");
          setLocalBookmarks(Array.isArray(saved) ? saved : []);
        } catch {
          setLocalBookmarks([]);
        }
        writeUrlState(project, dashFile, init, true);
        // Optional deep-link (?yaml=dashboard | ?yaml=flow | ?yaml=charts:1)
        const yamlParam = initialYamlParam.current;
        initialYamlParam.current = null;
        if (yamlParam === "dashboard") {
          setEditorTarget({ mode: "dashboard", title: `Full Dashboard (${dashFile})` });
        } else if (yamlParam === "flow") {
          setEditorTarget({ mode: "flow", title: "Dataset Mapping (flow.yaml)" });
        } else if (yamlParam && yamlParam.includes(":")) {
          const [sec, idxStr] = yamlParam.split(":");
          const idx = parseInt(idxStr, 10);
          const item = spec?.[sec]?.[idx];
          if (item) {
            const kind = sec.replace(/s$/, "");
            const label = kind.charAt(0).toUpperCase() + kind.slice(1);
            setEditorTarget({ mode: "component", section: sec, index: idx, title: `${label}: ${item.title || item.label || item.field}` });
          }
        }
      })
      .catch((e) => setError(e.message));
  }, [project, dashFile]);

  // 3b. Support browser Back / Forward navigation
  useEffect(() => {
    const onPopState = () => {
      const parsed = readUrlState();
      if (parsed.project && parsed.project !== project) {
        pendingUrlNav.current = parsed.nav;
        initialUrl.current.dashFile = parsed.dashFile;
        setProject(parsed.project);
      } else if (parsed.dashFile && parsed.dashFile !== dashFile) {
        pendingUrlNav.current = parsed.nav;
        setDashFile(parsed.dashFile);
      } else if (dashboard) {
        const next = createInitialState(dashboard, parsed.nav);
        setNavState(next);
        setSearchDraft(next.q || "");
      }
    };
    window.addEventListener("popstate", onPopState);
    return () => window.removeEventListener("popstate", onPopState);
  }, [project, dashFile, dashboard]);

  // 4. Execute Solr JSON Facet query whenever dashboard or navState changes
  useEffect(() => {
    if (!project || !dashboard || !navState) return;
    writeUrlState(project, dashFile, navState, false);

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
        setResult(parseSolrResponse(dashboard, raw, derivedMap, navState));
      })
      .catch((e) => {
        if (e.name !== "AbortError" && !controller.signal.aborted) setError(e.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });

    return () => controller.abort();
  }, [project, dashFile, dashboard, navState]);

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

  const refinePair = useCallback((rowField, rowVal, colField, colVal) => {
    setNavState((prev) => {
      const nextFilters = { ...prev.filters };
      const addVal = (field, val) => {
        const cur = nextFilters[field] || [];
        if (!cur.includes(val)) nextFilters[field] = [...cur, val];
      };
      addVal(rowField, rowVal);
      addVal(colField, colVal);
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

  const toggleRange = useCallback((field, start, end, label, inclusive = false) => {
    setNavState((prev) => {
      const nextRanges = { ...prev.rangeFilters };
      if (nextRanges[field]?.start === start && nextRanges[field]?.end === end) {
        delete nextRanges[field];
      } else {
        nextRanges[field] = { start, end, label, inclusive };
      }
      return { ...prev, rangeFilters: nextRanges, page: 0 };
    });
  }, []);

  const applyCustomRange = (def) => {
    const draft = customRanges[def.field] || {};
    const rawMin = (draft.min ?? "").trim();
    const rawMax = (draft.max ?? "").trim();
    if (!rawMin && !rawMax) return;
    if (def.type === "date_range") {
      const start = rawMin ? `${rawMin}T00:00:00Z` : "*";
      const end = rawMax ? `${rawMax}T23:59:59Z` : "*";
      const label = `${rawMin || "…"} to ${rawMax || "…"}`;
      setNavState((prev) => ({
        ...prev,
        rangeFilters: { ...prev.rangeFilters, [def.field]: { start, end, label, inclusive: true } },
        page: 0,
      }));
    } else {
      const start = rawMin !== "" ? Number(rawMin) : "*";
      const end = rawMax !== "" ? Number(rawMax) : "*";
      const label = `${rawMin || "0"} – ${rawMax || "∞"}`;
      setNavState((prev) => ({
        ...prev,
        rangeFilters: { ...prev.rangeFilters, [def.field]: { start, end, label, inclusive: true } },
        page: 0,
      }));
    }
  };

  const applyPreset = (preset) => {
    if (!dashboard) return;
    const next = createInitialState(dashboard, {
      q: preset.q || "",
      filters: preset.filters || {},
      hierFilter: preset.hierFilter || {},
      rangeFilters: preset.rangeFilters || {},
      rollup: typeof preset.rollup === "boolean" ? preset.rollup : Boolean(dashboard.default_rollup?.enabled),
      sort: preset.sort || dashboard.records_table?.default_sort || "score desc",
    });
    setSearchDraft(next.q || "");
    setNavState(next);
  };

  const saveCurrentBookmark = () => {
    if (!project || !dashFile || !navState) return;
    const name = window.prompt("Bookmark name for current view:");
    if (!name || !name.trim()) return;
    const entry = {
      id: `bm_${Date.now()}`,
      label: name.trim(),
      q: navState.q || "",
      filters: navState.filters || {},
      hierFilter: navState.hierFilter || {},
      rangeFilters: navState.rangeFilters || {},
      rollup: Boolean(navState.rollup),
      sort: navState.sort,
    };
    const next = [...localBookmarks, entry];
    setLocalBookmarks(next);
    try {
      localStorage.setItem(`facetdash_bookmarks::${project}::${dashFile}`, JSON.stringify(next));
    } catch { /* ignore storage quota */ }
  };

  const removeBookmark = (id) => {
    const next = localBookmarks.filter((b) => b.id !== id);
    setLocalBookmarks(next);
    try {
      localStorage.setItem(`facetdash_bookmarks::${project}::${dashFile}`, JSON.stringify(next));
    } catch { /* ignore */ }
  };

  const handleChartClick = useCallback((chartDef, bucket, seriesName = null) => {
    const cf = chartDef.facet;
    if (!cf) return;
    // Stacked charts cross-filter BOTH the X-axis bucket and the stacked series dimension
    if ((chartDef.type === "stacked_bar" || chartDef.type === "stacked_area") && chartDef.stack_by?.field && seriesName) {
      toggleTerm(chartDef.stack_by.field, String(seriesName));
    }
    if (cf.type === "terms") {
      toggleTerm(cf.field, String(bucket.val));
    } else if (cf.type === "date_range") {
      const startIso = String(bucket.val);
      const d = new Date(startIso);
      d.setUTCMonth(d.getUTCMonth() + 1);
      toggleRange(cf.field, startIso, d.toISOString(), bucket.label);
    }
  }, [toggleTerm, toggleRange]);

  const handleFacetSearchInput = (field, value) => {
    setFacetSearchDraft((prev) => ({ ...prev, [field]: value }));
    clearTimeout(debounceTimers.current[field]);
    debounceTimers.current[field] = setTimeout(() => {
      setNavState((prev) => ({
        ...prev,
        facetSearch: { ...prev.facetSearch, [field]: value },
      }));
    }, 200);
  };

  const expandFacetLimit = (field, currentLimit, step = 15) => {
    setNavState((prev) => ({
      ...prev,
      facetLimits: { ...prev.facetLimits, [field]: currentLimit + step },
    }));
  };

  const resetFacetLimit = (field) => {
    setNavState((prev) => {
      const next = { ...prev.facetLimits };
      delete next[field];
      return { ...prev, facetLimits: next };
    });
  };

  const toggleFacetSort = (field, currentSort) => {
    const nextSort = currentSort === "metric_desc" ? "count_desc" : "metric_desc";
    setNavState((prev) => ({
      ...prev,
      facetSorts: { ...prev.facetSorts, [field]: nextSort },
    }));
  };

  const handleSearchInput = (val) => {
    setSearchDraft(val);
    clearTimeout(taTimer.current);
    if (!project || !dashboard || val.trim().length < 2) {
      setSuggestions(null);
      return;
    }
    taTimer.current = setTimeout(async () => {
      try {
        const payload = compileTypeaheadQuery(dashboard, val);
        const resp = await fetch(`/solr/${encodeURIComponent(project)}/query`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        if (!resp.ok) return;
        const raw = await resp.json();
        const dims = [];
        const facetFields = raw.facet_counts?.facet_fields || {};
        for (const f of (dashboard.facets || []).filter((x) => x.type === "terms").slice(0, 3)) {
          const pairs = facetFields[f.field] || [];
          for (let i = 0; i < pairs.length; i += 2) {
            dims.push({ field: f.field, label: f.label, val: String(pairs[i]), count: Number(pairs[i + 1]) });
          }
        }
        const titleField = (dashboard.records_table?.columns || []).find((c) => c.field.startsWith("txt_"))?.field || "txt_title";
        const titles = (raw.response?.docs || [])
          .map((d) => d[titleField])
          .filter(Boolean);
        if (dims.length > 0 || titles.length > 0) {
          setSuggestions({ dims: dims.slice(0, 6), titles });
        } else {
          setSuggestions(null);
        }
      } catch {
        setSuggestions(null);
      }
    }, 180);
  };

  const handleApplyDashboard = useCallback((nextDash) => {
    setDashboard(nextDash);
    setIsDirty(true);
  }, []);

  const handleResetDashboard = useCallback(() => {
    if (!savedDashboard) return;
    setDashboard(savedDashboard);
    setIsDirty(false);
  }, [savedDashboard]);

  const handleSearchSubmit = (e) => {
    e.preventDefault();
    setSuggestions(null);
    setNavState((prev) => ({ ...prev, q: searchDraft, page: 0 }));
  };

  const handleExportCsv = async () => {
    if (!project || !dashboard || !navState || exporting) return;
    setExporting(true);
    try {
      const form = buildCsvExportParams(dashboard, navState, 50000);
      const resp = await fetch(`/solr/${encodeURIComponent(project)}/select`, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: form.toString(),
      });
      if (!resp.ok) throw new Error(`CSV export failed (HTTP ${resp.status})`);
      const blob = await resp.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${project}_${dashboard.id || "export"}.csv`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e.message);
    } finally {
      setExporting(false);
    }
  };

  const renderHighlighted = (text) => {
    const str = String(text ?? "—");
    if (!str.includes("[[HL]]")) return str;
    const parts = str.split(/(\[\[HL\]\].*?\[\[\/HL\]\])/g);
    return parts.map((part) => {
      if (part.startsWith("[[HL]]") && part.endsWith("[[/HL]]")) {
        return html`<mark class="hl-mark">${part.slice(6, -7)}</mark>`;
      }
      return part;
    });
  };

  const clearAll = () => {
    if (!dashboard) return;
    setSearchDraft("");
    setFacetSearchDraft({});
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
          <img class="brand-logo" src="favicon.svg" alt="FacetDash" />
          <span>FacetDash</span>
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
          <div class="search-wrap">
            <input
              class="search-input"
              type="text"
              value=${searchDraft}
              onInput=${(e) => handleSearchInput(e.target.value)}
              onKeyDown=${(e) => { if (e.key === "Escape") setSuggestions(null); }}
              onBlur=${() => setTimeout(() => setSuggestions(null), 180)}
              placeholder=${dashboard?.default_search?.placeholder || "Search..."}
            />
            ${suggestions && html`
              <div class="typeahead-menu" onMouseDown=${(e) => e.preventDefault()}>
                ${suggestions.dims.length > 0 && html`
                  <div class="ta-section">Matching Refinements</div>
                  ${suggestions.dims.map((d) => html`
                    <div
                      class="ta-item"
                      onClick=${() => {
                        setSuggestions(null);
                        setSearchDraft("");
                        toggleTerm(d.field, d.val);
                      }}
                    >
                      <span><span class="ta-badge">${d.label}</span> ${d.val}</span>
                      <span class="ta-count">${d.count.toLocaleString()}</span>
                    </div>
                  `)}
                `}
                ${suggestions.titles.length > 0 && html`
                  <div class="ta-section">Matching Records</div>
                  ${suggestions.titles.map((t) => html`
                    <div
                      class="ta-item"
                      onClick=${() => {
                        setSuggestions(null);
                        setSearchDraft(t);
                        setNavState((prev) => ({ ...prev, q: t, page: 0 }));
                      }}
                    >
                      <span>${t}</span>
                    </div>
                  `)}
                `}
              </div>
            `}
          </div>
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

        ${dashboard && html`
          <button
            class="btn btn-dark"
            onClick=${() => setEditorTarget({ mode: "dashboard", title: `Full Dashboard (${dashFile})` })}
            title="Edit complete dashboard YAML"
          >
            Dashboard YAML ${isDirty ? "●" : ""}
          </button>
        `}

        ${project && html`
          <button
            class="btn btn-dark"
            onClick=${() => setEditorTarget({ mode: "flow", title: "Dataset Mapping (flow.yaml)" })}
            title="View & edit dataset ingestion mapping (flow.yaml)"
          >
            Dataset YAML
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
          ${(result?.facets || []).map(({ def, buckets, maxMetric, numBuckets }, facetIdx) => {
            const activeHier = navState?.hierFilter?.[def.field];
            const hierCrumbs = activeHier ? activeHier.slice(activeHier.indexOf("/") + 1).split("/") : [];
            const defaultLimit = def.limit || 15;
            const currentLimit = navState?.facetLimits?.[def.field] || defaultLimit;
            const activeSort = navState?.facetSorts?.[def.field] || def.sort_by || (def.metric ? "metric_desc" : "count_desc");
            const canShowMore = def.type !== "range" && buckets.length < numBuckets;
            const isExpanded = currentLimit > defaultLimit;

            return html`
              <div class="facet-card" key=${def.field}>
                <div class="facet-header">
                  <span>${def.label}</span>
                  <div style="display:flex; align-items:center; gap:5px;">
                    ${def.metric && def.type !== "range" && html`
                      <button
                        class="facet-sort-btn"
                        onClick=${() => toggleFacetSort(def.field, activeSort)}
                        title="Toggle sort between Metric and Count"
                      >
                        ${activeSort === "metric_desc" ? "By $" : "By #"}
                      </button>
                    `}
                    <span class="facet-badge">
                      ${def.type === "hierarchy" ? "Hierarchy" : def.multi_select === "OR" ? "Multi-OR" : def.type}
                    </span>
                    <button
                      class="yaml-edit-btn"
                      onClick=${() => setEditorTarget({ mode: "component", section: "facets", index: facetIdx, title: `Facet: ${def.label}` })}
                      title="Edit this facet's YAML"
                    >YAML</button>
                  </div>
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
                    value=${facetSearchDraft[def.field] ?? ""}
                    onInput=${(e) => handleFacetSearchInput(def.field, e.target.value)}
                  />
                `}

                ${(def.type === "range" || def.type === "date_range") && html`
                  <form
                    class="custom-range-form"
                    onSubmit=${(e) => { e.preventDefault(); applyCustomRange(def); }}
                  >
                    <input
                      class="range-input"
                      type=${def.type === "date_range" ? "date" : "number"}
                      placeholder=${def.type === "date_range" ? "From" : "Min"}
                      value=${customRanges[def.field]?.min ?? ""}
                      onInput=${(e) => setCustomRanges((p) => ({ ...p, [def.field]: { ...p[def.field], min: e.target.value } }))}
                    />
                    <span style="color:#94a3b8; font-size:11px;">–</span>
                    <input
                      class="range-input"
                      type=${def.type === "date_range" ? "date" : "number"}
                      placeholder=${def.type === "date_range" ? "To" : "Max"}
                      value=${customRanges[def.field]?.max ?? ""}
                      onInput=${(e) => setCustomRanges((p) => ({ ...p, [def.field]: { ...p[def.field], max: e.target.value } }))}
                    />
                    <button type="submit" class="range-go-btn">Go</button>
                  </form>
                `}

                <ul class="facet-list">
                  ${buckets.length === 0 && html`
                    <li style="padding:6px 8px; color:#94a3b8; font-size:12px;">No further refinements</li>
                  `}
                  ${buckets.map((b) => {
                    const isSelected = def.type === "range" || def.type === "date_range"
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
                      } else if (def.type === "date_range") {
                        const startIso = String(b.val);
                        const d = new Date(startIso);
                        const months = String(def.gap || "+6MONTHS").includes("1MONTH") ? 1 : 6;
                        d.setUTCMonth(d.getUTCMonth() + months);
                        toggleRange(def.field, startIso, d.toISOString(), `${b.label} (+${months}m)`);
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

                ${(canShowMore || isExpanded) && html`
                  <div class="facet-footer">
                    ${canShowMore && html`
                      <button class="facet-more-btn" onClick=${() => expandFacetLimit(def.field, currentLimit, 15)}>
                        Show more (${numBuckets - buckets.length} left)
                      </button>
                    `}
                    ${isExpanded && html`
                      <button class="facet-more-btn" onClick=${() => resetFacetLimit(def.field)}>
                        Show less
                      </button>
                    `}
                  </div>
                `}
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

          ${((dashboard?.presets?.length || 0) > 0 || localBookmarks.length > 0 || hasFilters) && html`
            <div class="presets-bar">
              <span class="presets-label">Quick Views:</span>
              ${(dashboard?.presets || []).map((pr) => html`
                <button key=${pr.id || pr.label} class="preset-pill" onClick=${() => applyPreset(pr)}>
                  ${pr.label}
                </button>
              `)}
              ${localBookmarks.map((bm) => html`
                <span key=${bm.id} class="preset-pill preset-local">
                  <span onClick=${() => applyPreset(bm)}>${bm.label}</span>
                  <button class="preset-del" onClick=${() => removeBookmark(bm.id)} title="Delete bookmark">×</button>
                </span>
              `)}
              ${hasFilters && html`
                <button class="preset-pill preset-pin" onClick=${saveCurrentBookmark}>+ Pin View</button>
              `}
            </div>
          `}

          <!-- KPI Strip -->
          ${result?.kpis?.length > 0 && html`
            <section class="kpi-section">
              <div class="section-bar">
                <span class="section-bar-label">Key Metrics (KPIs)</span>
                <button
                  class="yaml-edit-btn"
                  onClick=${() => setEditorTarget({ mode: "component", section: "kpis", title: "KPIs Block" })}
                  title="Edit KPIs YAML"
                >YAML</button>
              </div>
              <div class="kpi-grid">
                ${result.kpis.map((k) => html`
                  <div class="kpi-card" key=${k.id}>
                    <div class="kpi-label">${k.label}</div>
                    <div class="kpi-value">${formatValue(k.value, k.format)}</div>
                    ${k.shareOfTotal !== null && k.shareOfTotal !== undefined && html`
                      <div class="kpi-share">${(k.shareOfTotal * 100).toFixed(1)}% of total</div>
                    `}
                  </div>
                `)}
              </div>
            </section>
          `}

          <!-- Charts -->
          ${result?.charts?.length > 0 && html`
            <section class="chart-grid">
              ${result.charts.map((ch, chartIdx) => html`
                <${ChartCard}
                  key=${ch.def.id}
                  chart=${ch}
                  onBucketClick=${handleChartClick}
                  onEditYaml=${() => setEditorTarget({ mode: "component", section: "charts", index: chartIdx, title: `Chart: ${ch.def.title}` })}
                />
              `)}
            </section>
          `}

          <!-- 2D Pivot / Cross-Tab Matrices -->
          ${(result?.pivots || []).map((pv, pivotIdx) => html`
            <${PivotCard}
              key=${pv.def.id}
              pivot=${pv}
              onCellClick=${refinePair}
              onSingleRefine=${toggleTerm}
              onEditYaml=${() => setEditorTarget({ mode: "component", section: "pivots", index: pivotIdx, title: `Pivot: ${pv.def.title}` })}
            />
          `)}

          <!-- Records Table -->
          ${result && dashboard?.records_table && html`
            <section class="card">
              <div class="card-header">
                <span>
                  ${`${navState?.rollup ? "Rolled-Up Entities" : "Matching Records"} (${result.numFound.toLocaleString()})`}
                </span>
                <div style="display:flex; align-items:center; gap:8px;">
                  <span style="font-size:12px; color:#64748b; font-weight:400;">
                    Sort: ${navState.sort}
                  </span>
                  <button class="btn" disabled=${exporting} onClick=${handleExportCsv} title="Download up to 50,000 filtered rows directly from Solr as CSV">
                    ${exporting ? "Exporting..." : "Export CSV"}
                  </button>
                  <button
                    class="yaml-edit-btn"
                    onClick=${() => setEditorTarget({ mode: "component", section: "records_table", title: "Records Table" })}
                    title="Edit records_table YAML"
                  >YAML</button>
                </div>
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
                      <tr key=${doc.id} class="row-clickable" onClick=${() => setSelectedDoc(doc)}>
                        ${(dashboard.records_table.columns || []).map((col) => {
                          const rawVal = Array.isArray(doc[col.field]) ? doc[col.field].join(", ") : doc[col.field];
                          const hlVal = result.highlighting?.[doc.id]?.[col.field]?.[0];
                          const isNumeric = col.format === "currency" || col.format === "integer" || col.format === "number";
                          return html`
                            <td class=${isNumeric ? "td-num" : "td-text"} title=${rawVal ?? ""}>
                              ${hlVal
                                ? renderHighlighted(hlVal)
                                : col.format
                                  ? formatValue(rawVal, col.format === "currency" ? "currency_full" : col.format)
                                  : (rawVal ?? "—")}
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

      <!-- Record Detail Inspector Modal -->
      ${selectedDoc && html`
        <div class="modal-backdrop" onClick=${() => setSelectedDoc(null)}>
          <div class="modal-card" onClick=${(e) => e.stopPropagation()}>
            <div class="card-header">
              <span>Record Inspector — ${selectedDoc.id}</span>
              <button class="btn" onClick=${() => setSelectedDoc(null)}>Close</button>
            </div>
            <div class="modal-body">
              <table class="inspector-table">
                <tbody>
                  ${Object.entries(selectedDoc)
                    .filter(([k]) => k !== "_version_")
                    .sort(([a], [b]) => a.localeCompare(b))
                    .map(([k, v]) => html`
                      <tr key=${k}>
                        <td class="inspector-key">${k}</td>
                        <td class="inspector-val">
                          ${Array.isArray(v) ? v.join("  |  ") : String(v)}
                        </td>
                      </tr>
                    `)}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      `}
      <!-- YAML Editor Slide-Over Drawer -->
      <${YamlEditorDrawer}
        target=${editorTarget}
        project=${project}
        dashFile=${dashFile}
        dashboard=${dashboard}
        isDirty=${isDirty}
        flowYamlText=${flowYamlText}
        flowError=${flowError}
        schemaFields=${schemaFields}
        onClose=${() => setEditorTarget(null)}
        onSwitchTarget=${(next) => setEditorTarget(next)}
        onApplyDashboard=${handleApplyDashboard}
        onResetDashboard=${handleResetDashboard}
        onUpdateFlowYaml=${(txt) => setFlowYamlText(txt)}
      />
    </div>
  `;
}

render(html`<${App} />`, document.getElementById("root"));
