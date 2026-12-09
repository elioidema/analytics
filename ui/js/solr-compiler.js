import { parseDerivedExpr, evalDerived, getCurrencySymbol } from "./metrics.js";

/**
 * Translates user-friendly aggregation aliases into native Solr JSON Facet functions
 * while preserving full backwards compatibility with native Solr syntax (e.g. hll(), unique()).
 */
export function normalizeSolrExpr(expr) {
  if (!expr || typeof expr !== "string") return expr;
  return expr
    .replace(/\b(?:count_distinct|distinct)\s*\(/gi, "hll(")
    .replace(/\bexact_distinct\s*\(/gi, "unique(");
}

function escapeSolrValue(v) {
  return String(v).replace(/\\/g, "\\\\").replace(/"/g, '\\"');
}

function expandSynonyms(rawQuery, synonyms) {
  if (!rawQuery || !synonyms || typeof synonyms !== "object") return rawQuery;
  const entries = Object.entries(synonyms);
  if (entries.length === 0) return rawQuery;
  let expanded = rawQuery;
  for (const [term, alias] of entries) {
    const escaped = term.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    const re = new RegExp(`\\b${escaped}\\b`, "gi");
    if (re.test(expanded)) {
      const replacement = Array.isArray(alias)
        ? `("${escapeSolrValue(term)}" OR ${alias.map((a) => `"${escapeSolrValue(a)}"`).join(" OR ")})`
        : `("${escapeSolrValue(term)}" OR "${escapeSolrValue(alias)}")`;
      expanded = expanded.replace(re, replacement);
    }
  }
  return expanded;
}

const NON_TEXT_FIELD_RE = /^(num|int|dt|bool)_/i;
const PLAIN_WORD_RE = /^([+-]?)([A-Za-z0-9\u00C0-\u024F_]+)$/;
const HAS_LETTER_RE = /[A-Za-z\u00C0-\u024F]/;
const BOOLEAN_OPS = new Set(["AND", "OR", "NOT"]);

function isSearchableTextField(fieldEntry) {
  if (!fieldEntry) return false;
  const baseName = String(fieldEntry).trim().split("^")[0];
  if (!baseName || NON_TEXT_FIELD_RE.test(baseName)) return false;
  return baseName === "_text_" || baseName.startsWith("txt_") || baseName.startsWith("dim_");
}

/**
 * Resolves all searchable text fields for Solr edismax qf:
 *   - Keeps configured text/dimension fields (with boosts) from dashboard.default_search.fields
 *   - Strictly excludes numeric, date, and boolean fields (num_*, int_*, dt_*, bool_*)
 *   - Auto-includes all indexed txt_* fields discovered from Solr schema + records_table
 *   - Always includes _text_ (populated only from txt_* and dim_* in managed-schema.xml)
 */
export function resolveSearchFields(dashboard, schemaFields = []) {
  const fields = [];
  const seen = new Set();

  const add = (entry) => {
    if (!isSearchableTextField(entry)) return;
    const trimmed = String(entry).trim();
    const baseName = trimmed.split("^")[0];
    if (seen.has(baseName)) return;
    seen.add(baseName);
    fields.push(trimmed);
  };

  for (const f of dashboard?.default_search?.fields || []) add(f);
  for (const sf of schemaFields || []) {
    if (sf?.name && sf.name.startsWith("txt_")) add(sf.name);
  }
  for (const col of dashboard?.records_table?.columns || []) {
    if (col?.field && col.field.startsWith("txt_")) add(col.field);
  }
  add("_text_");
  return fields;
}

/**
 * Builds the Solr edismax query string:
 *   - Expands configured curation synonyms
 *   - Adds prefix partial-word matching for plain alphabetic words with length > 3
 *     (e.g. "postgr" -> "(postgr^2 OR postgr*)" to match "PostgreSQL" while boosting exact hits)
 *   - Leaves quoted phrases, boolean operators, explicit wildcards, field queries, and numbers/dates intact
 */
export function buildSearchQuery(rawQuery, synonyms = null, minPartialLen = 4) {
  const trimmed = String(rawQuery || "").trim();
  if (!trimmed || trimmed === "*:*") return "*:*";

  const expanded = expandSynonyms(trimmed, synonyms);
  const tokenRe = /"[^"]*"|\(|\)|\s+|[^\s()"]+/g;
  const tokens = expanded.match(tokenRe) || [expanded];

  return tokens
    .map((tok) => {
      if (!tok || /^\s+$/.test(tok) || tok === "(" || tok === ")" || tok.startsWith('"')) {
        return tok;
      }
      if (BOOLEAN_OPS.has(tok)) return tok;
      if (/[:*?~^[\]{}-]/.test(tok.replace(/^[+-]/, ""))) return tok;

      const m = tok.match(PLAIN_WORD_RE);
      if (!m) return tok;
      const sign = m[1];
      const word = m[2];
      if (word.length < minPartialLen || !HAS_LETTER_RE.test(word)) return tok;

      return `${sign}(${word}^2 OR ${word}*)`;
    })
    .join("");
}

export function createInitialState(dashboard, overrides = null) {
  const base = {
    q: "",
    filters: {},          // { fieldName: string[] }
    hierFilter: {},       // { fieldName: "1/Electronics/Audio" }
    rangeFilters: {},     // { fieldName: { start, end, label, inclusive? } }
    facetSearch: {},      // { fieldName: "son" }
    facetLimits: {},      // { fieldName: 30 }
    facetSorts: {},       // { fieldName: "metric_desc" | "count_desc" }
    rollup: Boolean(dashboard?.default_rollup?.enabled),
    sort: dashboard?.records_table?.default_sort || "score desc",
    page: 0,
  };
  if (!overrides) return base;
  return {
    ...base,
    q: typeof overrides.q === "string" ? overrides.q : base.q,
    filters: overrides.filters && typeof overrides.filters === "object" ? overrides.filters : base.filters,
    hierFilter: overrides.hierFilter && typeof overrides.hierFilter === "object" ? overrides.hierFilter : base.hierFilter,
    rangeFilters: overrides.rangeFilters && typeof overrides.rangeFilters === "object" ? overrides.rangeFilters : base.rangeFilters,
    rollup: typeof overrides.rollup === "boolean" ? overrides.rollup : base.rollup,
    sort: typeof overrides.sort === "string" ? overrides.sort : base.sort,
    page: typeof overrides.page === "number" ? overrides.page : base.page,
  };
}

function buildFilterQueries(dashboard, state) {
  const fq = [];

  for (const df of dashboard.curation?.default_filters || []) {
    if (df) fq.push(df);
  }

  for (const [field, values] of Object.entries(state.filters || {})) {
    if (!values || values.length === 0) continue;
    const fDef = (dashboard.facets || []).find((f) => f.field === field);
    const joinOp = fDef?.multi_select === "AND" ? " AND " : " OR ";
    const expr = values.map((v) => `"${escapeSolrValue(v)}"`).join(joinOp);
    fq.push(`{!tag=${field}}${field}:(${expr})`);
  }

  for (const [field, pathVal] of Object.entries(state.hierFilter || {})) {
    if (!pathVal) continue;
    fq.push(`{!tag=${field}}${field}:"${escapeSolrValue(pathVal)}"`);
  }

  for (const [field, range] of Object.entries(state.rangeFilters || {})) {
    if (!range) continue;
    const startBound = range.start !== "" && range.start !== null && range.start !== undefined ? range.start : "*";
    const endBound = range.end !== "" && range.end !== null && range.end !== undefined ? range.end : "*";
    const closeBracket = range.inclusive || endBound === "*" ? "]" : "}";
    fq.push(`{!tag=${field}}${field}:[${startBound} TO ${endBound}${closeBracket}`);
  }

  if (state.rollup && dashboard.default_rollup?.field) {
    const rField = dashboard.default_rollup.field;
    const rSort = dashboard.default_rollup.sort ? ` sort='${dashboard.default_rollup.sort}'` : "";
    fq.push(`{!collapse field=${rField}${rSort}}`);
  }

  return fq;
}

export function hasActiveNavigationFilters(state) {
  if (!state) return false;
  return (
    Boolean(state.q && state.q.trim()) ||
    Object.keys(state.filters || {}).length > 0 ||
    Object.keys(state.hierFilter || {}).length > 0 ||
    Object.keys(state.rangeFilters || {}).length > 0
  );
}

export function compileSolrQuery(dashboard, state, schemaFields = []) {
  const fq = buildFilterQueries(dashboard, state);
  const facet = {};
  const derivedMap = {};
  const isFiltered = hasActiveNavigationFilters(state);

  // 2. Global KPIs + optional unfiltered baseline for "% of total" share badges
  const baselineFacets = {};
  for (const kpi of dashboard.kpis || []) {
    if (kpi.expr && kpi.expr !== "count()") {
      const solrExpr = normalizeSolrExpr(kpi.expr);
      facet[`kpi_${kpi.id}`] = solrExpr;
      if (isFiltered && /^sum\(/i.test(solrExpr.trim())) {
        baselineFacets[`kpi_${kpi.id}`] = solrExpr;
      }
    } else if (kpi.derived) {
      const parsed = parseDerivedExpr(kpi.derived);
      if (parsed) {
        derivedMap[kpi.id] = parsed;
        if (parsed.left !== "count()") facet[`kpi_${kpi.id}__l`] = normalizeSolrExpr(parsed.left);
        if (parsed.right !== "count()") facet[`kpi_${kpi.id}__r`] = normalizeSolrExpr(parsed.right);
      }
    }
  }

  if (isFiltered && (dashboard.kpis || []).some((k) => k.expr === "count()" || /^sum\(/i.test(k.expr || ""))) {
    const baseFq = (dashboard.curation?.default_filters || []).filter(Boolean);
    if (state.rollup && dashboard.default_rollup?.field) {
      const rSort = dashboard.default_rollup.sort ? ` sort='${dashboard.default_rollup.sort}'` : "";
      baseFq.push(`{!collapse field=${dashboard.default_rollup.field}${rSort}}`);
    }
    facet.__baseline = {
      type: "query",
      q: "*:*",
      domain: baseFq.length > 0 ? { query: "*:*", filter: baseFq } : { query: "*:*" },
      facet: baselineFacets,
    };
  }

  // 3. Guided Navigation Sidebar Facets (defaults: type=terms, multi_select=OR except hierarchy=AND)
  for (const f of dashboard.facets || []) {
    const key = `f_${f.field}`;
    const fType = f.type || "terms";
    const multiSelect = f.multi_select || (fType === "hierarchy" ? "AND" : "OR");
    const subFacet = f.metric ? { m: normalizeSolrExpr(f.metric) } : undefined;
    const excludeTag = multiSelect === "OR" || fType === "range" || fType === "date_range" ? f.field : null;
    const activeSort = state.facetSorts?.[f.field] || f.sort_by || (f.metric ? "metric_desc" : "count_desc");
    const sortClause = f.metric && activeSort === "metric_desc" ? "m desc" : "count desc";
    const limit = state.facetLimits?.[f.field] || f.limit || 15;

    if (fType === "hierarchy") {
      const activePath = state.hierFilter?.[f.field];
      let prefix = "0/";
      if (activePath) {
        const slashIdx = activePath.indexOf("/");
        const depth = parseInt(activePath.slice(0, slashIdx), 10);
        const rawPath = activePath.slice(slashIdx + 1);
        prefix = `${depth + 1}/${rawPath}/`;
      }
      const obj = {
        type: "terms",
        field: f.field,
        prefix,
        limit,
        numBuckets: true,
        mincount: 1,
        sort: sortClause,
      };
      if (subFacet) obj.facet = subFacet;
      facet[key] = obj;
    } else if (f.type === "range" || f.type === "date_range") {
      const obj = {
        type: "range",
        field: f.field,
        start: f.start ?? (f.type === "date_range" ? "2025-01-01T00:00:00Z" : 0),
        end: f.end ?? (f.type === "date_range" ? "2027-01-01T00:00:00Z" : 2500),
        gap: f.gap ?? (f.type === "date_range" ? "+6MONTHS" : 500),
        mincount: 1,
      };
      if (excludeTag) obj.domain = { excludeTags: excludeTag };
      if (subFacet) obj.facet = subFacet;
      facet[key] = obj;
    } else {
      const searchStr = state.facetSearch?.[f.field]?.trim();
      const obj = {
        type: "terms",
        field: f.field,
        limit: searchStr ? Math.max(limit, 250) : limit,
        numBuckets: true,
        mincount: 1,
        sort: sortClause,
      };
      if (excludeTag) obj.domain = { excludeTags: excludeTag };
      if (subFacet) obj.facet = subFacet;
      facet[key] = obj;
    }
  }

  // 4. Dashboard Charts (supports line, bar, horizontal_bar, pie, donut, stacked_bar, stacked_area, and type: newline breaks)
  for (const ch of dashboard.charts || []) {
    if (!ch || ch.type === "newline") continue;
    const key = `c_${ch.id}`;
    const subFacet = {};
    for (const m of ch.metrics || []) {
      if (m.expr && m.expr !== "count()") subFacet[m.id] = normalizeSolrExpr(m.expr);
    }
    const isStacked = (ch.type === "stacked_bar" || ch.type === "stacked_area") && ch.stack_by?.field;
    if (isStacked) {
      const primaryM = ch.metrics?.[0];
      const stackSub = primaryM?.expr && primaryM.expr !== "count()" ? { v: normalizeSolrExpr(primaryM.expr) } : undefined;
      subFacet.__stack = {
        type: "terms",
        field: ch.stack_by.field,
        limit: ch.stack_by.limit || 6,
        mincount: 1,
        sort: stackSub ? "v desc" : "count desc",
        ...(stackSub ? { facet: stackSub } : {}),
      };
    }

    const cf = ch.facet || {};
    if (cf.type === "date_range" || cf.type === "range") {
      facet[key] = {
        type: "range",
        field: cf.field,
        start: cf.start,
        end: cf.end,
        gap: cf.gap,
        mincount: 1,
        facet: subFacet,
      };
    } else {
      const obj = {
        type: "terms",
        field: cf.field,
        limit: cf.limit || 10,
        mincount: 1,
        sort: cf.sort_by || "count desc",
        facet: subFacet,
      };
      if (ch.exclude_self && state.filters?.[cf.field]?.length) {
        obj.domain = { excludeTags: cf.field };
      }
      facet[key] = obj;
    }
  }

  // 5. 2D Pivot / Cross-Tab Widgets (Nested Solr JSON Facets)
  for (const pv of dashboard.pivots || []) {
    const key = `p_${pv.id}`;
    const cellMetrics = {};
    for (const m of pv.metrics || []) {
      if (m.expr && m.expr !== "count()") cellMetrics[m.id] = normalizeSolrExpr(m.expr);
    }
    const primaryMetricId = (pv.metrics || []).find((m) => m.expr && m.expr !== "count()")?.id;
    facet[key] = {
      type: "terms",
      field: pv.rows.field,
      limit: pv.rows.limit || 10,
      mincount: 1,
      sort: primaryMetricId ? `${primaryMetricId} desc` : "count desc",
      facet: {
        ...cellMetrics,
        cols: {
          type: "terms",
          field: pv.cols.field,
          limit: pv.cols.limit || 8,
          mincount: 1,
          sort: primaryMetricId ? `${primaryMetricId} desc` : "count desc",
          facet: cellMetrics,
        },
      },
    };
  }

  const pageSize = dashboard.records_table?.page_size || 25;
  const searchQuery = buildSearchQuery(state.q, dashboard.curation?.synonyms);

  const params = { fq };
  const bq = [...(dashboard.curation?.boost_queries || [])];
  for (const pinId of dashboard.curation?.pin_ids || []) {
    bq.push(`id:"${escapeSolrValue(pinId)}"^10000`);
  }

  if (searchQuery !== "*:*") {
    params.defType = "edismax";
    params.qf = resolveSearchFields(dashboard, schemaFields).join(" ");
    if (bq.length > 0) params.bq = bq;
    const textCols = (dashboard.records_table?.columns || [])
      .map((c) => c.field)
      .filter((f) => f.startsWith("txt_"));
    if (textCols.length > 0) {
      params.hl = true;
      params["hl.fl"] = textCols.join(",");
      params["hl.simple.pre"] = "[[HL]]";
      params["hl.simple.post"] = "[[/HL]]";
      params["hl.fragsize"] = 0;
    }
  } else if (bq.length > 0) {
    params.defType = "edismax";
    params.bq = bq;
  }

  const solrPayload = {
    query: searchQuery,
    offset: (state.page || 0) * pageSize,
    limit: pageSize,
    sort: state.sort || dashboard.records_table?.default_sort || "score desc",
    params,
    facet,
  };

  return { solrPayload, derivedMap };
}

export function compileTypeaheadQuery(dashboard, term, schemaFields = []) {
  const clean = term.trim();
  const expanded = expandSynonyms(clean, dashboard.curation?.synonyms);
  const query =
    expanded === clean && clean.length >= 2 && !clean.endsWith("*") && /[a-zA-Z0-9\u00C0-\u024F]$/.test(clean)
      ? buildSearchQuery(clean, dashboard.curation?.synonyms, 2)
      : expanded;

  const searchableFields = (dashboard.facets || [])
    .filter((f) => !f.type || f.type === "terms")
    .slice(0, 3)
    .map((f) => f.field);

  const titleField = (dashboard.records_table?.columns || []).find((c) => c.field.startsWith("txt_"))?.field || "txt_title";
  return {
    query,
    limit: 5,
    fields: ["id", titleField],
    params: {
      defType: "edismax",
      qf: resolveSearchFields(dashboard, schemaFields).join(" "),
      fq: dashboard.default_rollup?.field ? [`{!collapse field=${dashboard.default_rollup.field}}`] : [],
      facet: "true",
      "facet.field": searchableFields,
      "facet.contains": clean,
      "facet.contains.ignoreCase": "true",
      "facet.limit": 4,
      "facet.mincount": 1,
    },
  };
}

export function buildCsvExportParams(dashboard, state, maxRows = 50000, schemaFields = []) {
  const fq = buildFilterQueries(dashboard, state);
  const searchQuery = buildSearchQuery(state.q, dashboard.curation?.synonyms);
  const cols = (dashboard.records_table?.columns || []).map((c) => c.field);

  const form = new URLSearchParams();
  form.set("wt", "csv");
  form.set("q", searchQuery);
  form.set("rows", String(maxRows));
  form.set("sort", state.sort || dashboard.records_table?.default_sort || "score desc");
  if (cols.length > 0) form.set("fl", cols.join(","));
  if (searchQuery !== "*:*") {
    form.set("defType", "edismax");
    form.set("qf", resolveSearchFields(dashboard, schemaFields).join(" "));
  }
  for (const f of fq) form.append("fq", f);
  return form;
}

export function parseSolrResponse(dashboard, raw, derivedMap, state = null, formatOpts = null) {
  const numFound = raw?.response?.numFound ?? 0;
  const docs = raw?.response?.docs ?? [];
  const highlighting = raw?.highlighting || {};
  const qTime = raw?.responseHeader?.QTime ?? 0;
  const facetsRaw = raw?.facets || {};
  const baselineRaw = facetsRaw.__baseline || null;
  const sym = formatOpts?.currencySymbol || getCurrencySymbol(formatOpts?.currency, formatOpts?.locale);

  // Parse KPIs + "% of total" share when filtered
  const kpis = (dashboard.kpis || []).map((kpi) => {
    let value;
    let baselineValue = null;
    if (kpi.expr === "count()") {
      value = numFound;
      if (baselineRaw) baselineValue = baselineRaw.count ?? null;
    } else if (kpi.expr) {
      value = facetsRaw[`kpi_${kpi.id}`] ?? 0;
      if (baselineRaw && baselineRaw[`kpi_${kpi.id}`] !== undefined) {
        baselineValue = baselineRaw[`kpi_${kpi.id}`];
      }
    } else if (kpi.derived && derivedMap[kpi.id]) {
      const d = derivedMap[kpi.id];
      const leftVal = d.left === "count()" ? numFound : facetsRaw[`kpi_${kpi.id}__l`];
      const rightVal = d.right === "count()" ? numFound : facetsRaw[`kpi_${kpi.id}__r`];
      value = evalDerived(d, leftVal, rightVal);
    }
    const shareOfTotal =
      baselineValue !== null && Number(baselineValue) > 0
        ? Number(value) / Number(baselineValue)
        : null;
    return { ...kpi, value, baselineValue, shareOfTotal };
  });

  // Parse Sidebar Facets
  const facets = (dashboard.facets || []).map((f) => {
    const rawF = facetsRaw[`f_${f.field}`] || {};
    const searchNeedle = state?.facetSearch?.[f.field]?.trim()?.toLowerCase() || "";
    let buckets = (rawF.buckets || []).map((b) => {
      let label = String(b.val);
      if (f.type === "hierarchy") {
        const parts = label.split("/");
        label = parts[parts.length - 1];
      } else if (f.type === "range") {
        const start = Number(b.val);
        const end = start + Number(f.gap ?? 500);
        const isPlainNum = f.format === "number" || f.format === "integer";
        label = isPlainNum ? `${start} – ${end}` : `${sym}${start} – ${sym}${end}`;
      } else if (f.type === "date_range") {
        label = String(b.val).slice(0, 10);
      }
      return {
        val: b.val,
        label,
        count: b.count,
        metricVal: b.m ?? null,
      };
    });
    if (searchNeedle) {
      buckets = buckets.filter((b) => b.label.toLowerCase().includes(searchNeedle));
    }
    const maxMetric = buckets.reduce((acc, b) => Math.max(acc, Number(b.metricVal ?? b.count ?? 0)), 0);
    const numBuckets = searchNeedle ? buckets.length : (rawF.numBuckets ?? buckets.length);
    return { def: f, buckets, maxMetric, numBuckets };
  });

  // Parse Charts (including stacked_bar / stacked_area nested series and type: newline breaks)
  const charts = (dashboard.charts || []).map((ch, chartIndex) => {
    if (!ch || ch.type === "newline") {
      return { isNewline: true, chartIndex };
    }
    const rawC = facetsRaw[`c_${ch.id}`] || {};
    const seriesOrder = [];
    const seriesSeen = new Set();

    const buckets = (rawC.buckets || []).map((b) => {
      const label = ch.facet?.type === "date_range" ? String(b.val).slice(0, 7) : String(b.val);
      const metrics = {};
      for (const m of ch.metrics || []) {
        metrics[m.id] = m.expr === "count()" ? b.count : (b[m.id] ?? 0);
      }
      const stackValues = {};
      for (const sb of b.__stack?.buckets || []) {
        const sName = String(sb.val);
        if (!seriesSeen.has(sName)) {
          seriesSeen.add(sName);
          seriesOrder.push(sName);
        }
        stackValues[sName] = sb.v !== undefined ? sb.v : sb.count;
      }
      return { val: b.val, label, count: b.count, metrics, stackValues };
    });
    return { def: ch, chartIndex, buckets, stackSeries: seriesOrder };
  });

  // Parse 2D Pivots
  const pivots = (dashboard.pivots || []).map((pv) => {
    const rawP = facetsRaw[`p_${pv.id}`] || {};
    const rowBuckets = rawP.buckets || [];
    const colOrder = [];
    const colSeen = new Set();

    const rows = rowBuckets.map((rb) => {
      const rowMetrics = {};
      for (const m of pv.metrics || []) {
        rowMetrics[m.id] = m.expr === "count()" ? rb.count : (rb[m.id] ?? 0);
      }
      const cells = {};
      for (const cb of rb.cols?.buckets || []) {
        const colVal = String(cb.val);
        if (!colSeen.has(colVal)) {
          colSeen.add(colVal);
          colOrder.push(colVal);
        }
        const cm = {};
        for (const m of pv.metrics || []) {
          cm[m.id] = m.expr === "count()" ? cb.count : (cb[m.id] ?? 0);
        }
        cells[colVal] = { count: cb.count, metrics: cm };
      }
      return { val: String(rb.val), count: rb.count, metrics: rowMetrics, cells };
    });

    return { def: pv, cols: colOrder, rows };
  });

  return { numFound, qTime, docs, highlighting, kpis, facets, charts, pivots };
}
