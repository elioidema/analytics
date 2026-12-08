import { parseDerivedExpr, evalDerived } from "./metrics.js";

function escapeSolrValue(v) {
  return String(v).replace(/\\/g, "\\\\").replace(/"/g, '\\"');
}

export function createInitialState(dashboard, overrides = null) {
  const base = {
    q: "",
    filters: {},          // { fieldName: string[] }
    hierFilter: {},       // { fieldName: "1/Electronics/Audio" }
    rangeFilters: {},     // { fieldName: { start, end, label } }
    facetSearch: {},      // { fieldName: "son" }
    facetLimits: {},      // { fieldName: 30 } ("Show more" overrides)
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

export function compileSolrQuery(dashboard, state) {
  const fq = [];
  const facet = {};
  const derivedMap = {};

  // 1. Filters -> tagged Solr filter queries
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
    fq.push(`{!tag=${field}}${field}:[${range.start} TO ${range.end}}`);
  }

  if (state.rollup && dashboard.default_rollup?.field) {
    const rField = dashboard.default_rollup.field;
    const rSort = dashboard.default_rollup.sort ? ` sort='${dashboard.default_rollup.sort}'` : "";
    fq.push(`{!collapse field=${rField}${rSort}}`);
  }

  // 2. Global KPIs
  for (const kpi of dashboard.kpis || []) {
    if (kpi.expr && kpi.expr !== "count()") {
      facet[`kpi_${kpi.id}`] = kpi.expr;
    } else if (kpi.derived) {
      const parsed = parseDerivedExpr(kpi.derived);
      if (parsed) {
        derivedMap[kpi.id] = parsed;
        facet[`kpi_${kpi.id}__l`] = parsed.left;
        facet[`kpi_${kpi.id}__r`] = parsed.right;
      }
    }
  }

  // 3. Guided Navigation Sidebar Facets
  for (const f of dashboard.facets || []) {
    const key = `f_${f.field}`;
    const subFacet = f.metric ? { m: f.metric } : undefined;
    const excludeTag = f.multi_select === "OR" || f.type === "range" ? f.field : null;
    const activeSort = state.facetSorts?.[f.field] || f.sort_by || (f.metric ? "metric_desc" : "count_desc");
    const sortClause = f.metric && activeSort === "metric_desc" ? "m desc" : "count desc";
    const limit = state.facetLimits?.[f.field] || f.limit || 15;

    if (f.type === "hierarchy") {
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
    } else if (f.type === "range") {
      const obj = {
        type: "range",
        field: f.field,
        start: f.start ?? 0,
        end: f.end ?? 2500,
        gap: f.gap ?? 500,
        mincount: 1,
      };
      if (excludeTag) obj.domain = { excludeTags: excludeTag };
      if (subFacet) obj.facet = subFacet;
      facet[key] = obj;
    } else {
      const obj = {
        type: "terms",
        field: f.field,
        limit,
        numBuckets: true,
        mincount: 1,
        sort: sortClause,
      };
      if (excludeTag) obj.domain = { excludeTags: excludeTag };
      const searchStr = state.facetSearch?.[f.field]?.trim();
      if (searchStr) {
        obj.contains = searchStr;
        obj.containsIgnoreCase = true;
      }
      if (subFacet) obj.facet = subFacet;
      facet[key] = obj;
    }
  }

  // 4. Dashboard Charts (respect all active filters unless exclude_self: true)
  for (const ch of dashboard.charts || []) {
    const key = `c_${ch.id}`;
    const subFacet = {};
    for (const m of ch.metrics || []) {
      if (m.expr && m.expr !== "count()") subFacet[m.id] = m.expr;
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
      if (m.expr && m.expr !== "count()") cellMetrics[m.id] = m.expr;
    }
    const primaryMetricId = (pv.metrics || []).find((m) => m.expr && m.expr !== "count()")?.id;
    const rowFacet = {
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
    facet[key] = rowFacet;
  }

  const pageSize = dashboard.records_table?.page_size || 25;
  const searchQuery = state.q && state.q.trim().length > 0 ? state.q.trim() : "*:*";
  const params = { fq };
  if (searchQuery !== "*:*") {
    params.defType = "edismax";
    params.qf = (dashboard.default_search?.fields || ["_text_"]).join(" ");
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

export function parseSolrResponse(dashboard, raw, derivedMap) {
  const numFound = raw?.response?.numFound ?? 0;
  const docs = raw?.response?.docs ?? [];
  const qTime = raw?.responseHeader?.QTime ?? 0;
  const facetsRaw = raw?.facets || {};

  // Parse KPIs
  const kpis = (dashboard.kpis || []).map((kpi) => {
    let value;
    if (kpi.expr === "count()") {
      value = numFound;
    } else if (kpi.expr) {
      value = facetsRaw[`kpi_${kpi.id}`] ?? 0;
    } else if (kpi.derived && derivedMap[kpi.id]) {
      value = evalDerived(
        derivedMap[kpi.id],
        facetsRaw[`kpi_${kpi.id}__l`],
        facetsRaw[`kpi_${kpi.id}__r`]
      );
    }
    return { ...kpi, value };
  });

  // Parse Sidebar Facets
  const facets = (dashboard.facets || []).map((f) => {
    const rawF = facetsRaw[`f_${f.field}`] || {};
    const buckets = (rawF.buckets || []).map((b) => {
      let label = String(b.val);
      if (f.type === "hierarchy") {
        const parts = label.split("/");
        label = parts[parts.length - 1];
      } else if (f.type === "range") {
        const start = Number(b.val);
        const end = start + Number(f.gap ?? 500);
        label = `$${start} – $${end}`;
      }
      return {
        val: b.val,
        label,
        count: b.count,
        metricVal: b.m ?? null,
      };
    });
    const maxMetric = buckets.reduce((acc, b) => Math.max(acc, Number(b.metricVal ?? b.count ?? 0)), 0);
    const numBuckets = rawF.numBuckets ?? buckets.length;
    return { def: f, buckets, maxMetric, numBuckets };
  });

  // Parse Charts
  const charts = (dashboard.charts || []).map((ch) => {
    const rawC = facetsRaw[`c_${ch.id}`] || {};
    const buckets = (rawC.buckets || []).map((b) => {
      const label = ch.facet?.type === "date_range" ? String(b.val).slice(0, 7) : String(b.val);
      const metrics = {};
      for (const m of ch.metrics || []) {
        metrics[m.id] = m.expr === "count()" ? b.count : (b[m.id] ?? 0);
      }
      return { val: b.val, label, count: b.count, metrics };
    });
    return { def: ch, buckets };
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

  return { numFound, qTime, docs, kpis, facets, charts, pivots };
}
