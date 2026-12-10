import test from "node:test";
import assert from "node:assert/strict";
import {
  normalizeSolrExpr,
  compileMetricExpr,
  describeFilterScope,
  resolveSearchFields,
  buildSearchQuery,
  createInitialState,
  hasActiveNavigationFilters,
  compileSolrQuery,
  compileTypeaheadQuery,
  buildCsvExportParams,
  parseSolrResponse,
  normalizeHierPaths,
  toggleHierPath,
  isHierDescendantSelected,
} from "../js/solr-compiler.js";
import { getFormatOptions } from "../js/metrics.js";

const sampleDashboard = {
  id: "test_dash",
  title: "Test Dashboard",
  currency: "EUR",
  default_search: { fields: ["txt_title^3", "_text_"] },
  curation: {
    synonyms: { anc: "noise cancelling" },
    default_filters: ["bool_active:true"],
    pin_ids: ["PIN-1"],
  },
  default_rollup: { enabled: false, field: "rollup_id", sort: "num_revenue desc" },
  kpis: [
    { id: "orders", label: "Orders", expr: "count()", format: "integer" },
    { id: "rev", label: "Revenue", expr: "sum(num_revenue)", format: "currency" },
    { id: "buyers", label: "Buyers", expr: "distinct(dim_customer_id)", format: "integer" },
    { id: "margin", label: "Margin", derived: "sum(num_profit) / sum(num_revenue)", format: "percent" },
  ],
  facets: [
    { field: "dim_brand", label: "Brand", metric: "sum(num_revenue)" },
    { field: "hier_category", label: "Category", type: "hierarchy", metric: "sum(num_revenue)" },
    { field: "num_price", label: "Price", type: "range", start: 0, end: 1000, gap: 500 },
    { field: "num_qty", label: "Qty", type: "range", start: 0, end: 10, gap: 5, format: "integer" },
  ],
  charts: [
    {
      id: "monthly",
      title: "Monthly",
      type: "stacked_bar",
      facet: { field: "dt_order_date", type: "date_range", start: "2025-01-01T00:00:00Z", end: "2026-01-01T00:00:00Z", gap: "+1MONTH" },
      stack_by: { field: "dim_channel", limit: 4 },
      metrics: [{ id: "revenue", expr: "sum(num_revenue)", format: "currency" }],
    },
    { type: "newline" },
    {
      id: "brands",
      title: "Brands",
      type: "bar",
      exclude_self: true,
      facet: { field: "dim_brand", type: "terms", limit: 5 },
      metrics: [{ id: "u", expr: "count_distinct(dim_customer_id)", format: "integer" }],
    },
  ],
  pivots: [
    {
      id: "rx",
      title: "Brand x Channel",
      rows: { field: "dim_brand", limit: 5 },
      cols: { field: "dim_channel", limit: 4 },
      metrics: [
        { id: "rev", expr: "sum(num_revenue)", format: "currency" },
        { id: "u", expr: "exact_distinct(dim_customer_id)", format: "integer" },
      ],
    },
  ],
  records_table: {
    page_size: 20,
    default_sort: "num_revenue desc",
    columns: [
      { field: "txt_title", label: "Product" },
      { field: "num_revenue", label: "Revenue", format: "currency" },
    ],
  },
};

test("normalizeSolrExpr translates friendly distinct aliases while preserving native Solr syntax", () => {
  assert.equal(normalizeSolrExpr("distinct(dim_customer_id)"), "hll(dim_customer_id)");
  assert.equal(normalizeSolrExpr("count_distinct(dim_customer_id)"), "hll(dim_customer_id)");
  assert.equal(normalizeSolrExpr("DISTINCT(dim_brand)"), "hll(dim_brand)");
  assert.equal(normalizeSolrExpr("exact_distinct(dim_brand)"), "unique(dim_brand)");
  assert.equal(normalizeSolrExpr("hll(dim_customer_id)"), "hll(dim_customer_id)");
  assert.equal(normalizeSolrExpr("sum(num_revenue)"), "sum(num_revenue)");
});

test("compileSolrQuery handles synonyms, implicit OR facets, hierarchy prefix, baseline, distinct(), and newline breaks", () => {
  const state = createInitialState(sampleDashboard, {
    q: "anc",
    filters: { dim_brand: ["Sony", "Bose"] },
    hierFilter: { hier_category: "0/Electronics" },
    hierBrowse: { hier_category: "0/Electronics" },
    rangeFilters: { num_price: { start: 500, end: 1000, inclusive: true } },
    rollup: true,
  });
  assert.equal(hasActiveNavigationFilters(state), true);

  const { solrPayload, derivedMap } = compileSolrQuery(sampleDashboard, state);
  assert.ok(solrPayload.query.includes("noise cancelling"), "Synonym should expand");
  assert.equal(solrPayload.params.defType, "edismax");
  assert.equal(solrPayload.params.hl, true);
  assert.ok(solrPayload.params.bq.some((q) => q.includes('id:"PIN-1"^10000')));
  assert.ok(solrPayload.params.fq.includes("bool_active:true"));
  assert.ok(solrPayload.params.fq.some((f) => f.includes('{!tag=dim_brand}dim_brand:("Sony" OR "Bose")')));
  assert.ok(solrPayload.params.fq.some((f) => f.includes('{!tag=num_price}num_price:[500 TO 1000]')));
  assert.ok(solrPayload.params.fq.some((f) => f.includes("{!collapse field=rollup_id")));

  // Facets & KPIs
  assert.equal(solrPayload.facet.kpi_buyers, "hll(dim_customer_id)");
  assert.ok(solrPayload.facet.__baseline, "Filtered state should emit __baseline facet for share-of-total");
  assert.deepEqual(solrPayload.facet.f_dim_brand.domain, { excludeTags: "dim_brand" });
  assert.equal(solrPayload.facet.f_hier_category.prefix, "1/Electronics/");
  assert.deepEqual(solrPayload.facet.f_hier_category.domain, { excludeTags: "hier_category" });

  // Charts & Pivots
  assert.equal(solrPayload.facet.c_undefined, undefined, "type: newline must not emit a Solr facet");
  assert.equal(solrPayload.facet.c_brands.facet.u, "hll(dim_customer_id)");
  assert.deepEqual(solrPayload.facet.c_brands.domain, { excludeTags: "dim_brand" });
  assert.equal(solrPayload.facet.p_rx.facet.u, "unique(dim_customer_id)");
  assert.ok(derivedMap.margin);
});

test("compileTypeaheadQuery and buildCsvExportParams include implicit terms facets and filters", () => {
  const ta = compileTypeaheadQuery(sampleDashboard, "son");
  assert.equal(ta.query, "(son^2 OR son*)");
  assert.deepEqual(ta.params["facet.field"], ["dim_brand"]);

  const state = createInitialState(sampleDashboard, { q: "anc", filters: { dim_brand: ["Sony"] } });
  const csvParams = buildCsvExportParams(sampleDashboard, state, 1000);
  assert.equal(csvParams.get("wt"), "csv");
  assert.equal(csvParams.get("rows"), "1000");
  assert.equal(csvParams.get("fl"), "txt_title,num_revenue");
  assert.ok(csvParams.get("q").includes("noise cancelling"));
  assert.ok(csvParams.getAll("fq").some((f) => f.includes('dim_brand:("Sony")')));
});

test("parseSolrResponse computes KPIs, shareOfTotal, EUR range labels, newline charts, and 2D pivots", () => {
  const state = createInitialState(sampleDashboard, { filters: { dim_brand: ["Sony"] } });
  const { derivedMap } = compileSolrQuery(sampleDashboard, state);
  const eur = getFormatOptions(sampleDashboard);

  const parsed = parseSolrResponse(
    sampleDashboard,
    {
      responseHeader: { QTime: 12 },
      response: { numFound: 50, docs: [{ id: "1", txt_title: "Sony XM5" }] },
      facets: {
        kpi_rev: 2500,
        kpi_buyers: 20,
        kpi_margin__l: 750,
        kpi_margin__r: 2500,
        __baseline: { count: 200, kpi_rev: 10000 },
        f_dim_brand: { numBuckets: 2, buckets: [{ val: "Sony", count: 50, m: 2500 }] },
        f_hier_category: { numBuckets: 1, buckets: [{ val: "1/Electronics/Audio", count: 50, m: 2500 }] },
        f_num_price: { buckets: [{ val: 0, count: 10 }, { val: 500, count: 40 }] },
        f_num_qty: { buckets: [{ val: 0, count: 50 }] },
        c_monthly: {
          buckets: [
            { val: "2025-01-01T00:00:00Z", count: 10, revenue: 500, __stack: { buckets: [{ val: "Online", count: 10, v: 500 }] } },
          ],
        },
        c_brands: { buckets: [{ val: "Sony", count: 50, u: 20 }] },
        p_rx: {
          buckets: [
            { val: "Sony", count: 50, rev: 2500, u: 20, cols: { buckets: [{ val: "Online", count: 50, rev: 2500, u: 20 }] } },
          ],
        },
      },
    },
    derivedMap,
    state,
    eur
  );

  assert.equal(parsed.kpis.find((k) => k.id === "orders").shareOfTotal, 0.25);
  assert.equal(parsed.kpis.find((k) => k.id === "rev").shareOfTotal, 0.25);
  assert.equal(parsed.kpis.find((k) => k.id === "margin").value, 0.3);
  assert.equal(parsed.facets.find((f) => f.def.field === "hier_category").buckets[0].label, "Audio");
  assert.equal(parsed.facets.find((f) => f.def.field === "num_price").buckets[0].label, "€0 – €500");
  assert.equal(parsed.facets.find((f) => f.def.field === "num_qty").buckets[0].label, "0 – 5");
  assert.equal(parsed.charts[1].isNewline, true);
  assert.deepEqual(parsed.charts[0].stackSeries, ["Online"]);
  assert.equal(parsed.pivots[0].rows[0].cells.Online.metrics.rev, 2500);
});

test("derived KPI expressions support count() without emitting invalid count() Solr facet", () => {
  const dash = {
    id: "conv",
    title: "Conv",
    kpis: [{ id: "conv_rate", label: "Conv Rate", derived: "sum(int_converted) / count()", format: "percent" }],
    facets: [],
    charts: [],
    pivots: [],
  };
  const state = createInitialState(dash);
  const { solrPayload, derivedMap } = compileSolrQuery(dash, state);
  assert.equal(solrPayload.facet.kpi_conv_rate__l, "sum(int_converted)");
  assert.equal(solrPayload.facet.kpi_conv_rate__r, undefined);

  const parsed = parseSolrResponse(
    dash,
    { response: { numFound: 200, docs: [] }, facets: { kpi_conv_rate__l: 10 } },
    derivedMap,
    state
  );
  assert.equal(parsed.kpis[0].value, 0.05);
});

test("resolveSearchFields searches all discovered txt_* fields and excludes numbers, dates, and booleans", () => {
  const dash = {
    default_search: {
      fields: ["txt_subject^3", "num_price^2", "int_qty", "dt_created_date", "bool_active"],
    },
    records_table: {
      columns: [{ field: "txt_subject" }, { field: "num_price" }],
    },
  };
  const schemaFields = [
    { name: "txt_subject", group: "text" },
    { name: "txt_description", group: "text" },
    { name: "txt_notes", group: "text" },
    { name: "num_resolution_hours", group: "num" },
    { name: "dt_created_date", group: "date" },
  ];

  const qf = resolveSearchFields(dash, schemaFields);
  assert.deepEqual(qf, ["txt_subject^3", "txt_description", "txt_notes", "_text_"]);
});

test("buildSearchQuery adds partial-word prefix matching for words with length > 3 while preserving operators and numbers", () => {
  assert.equal(buildSearchQuery("postgr"), "(postgr^2 OR postgr*)");
  assert.equal(buildSearchQuery("postgr waterm"), "(postgr^2 OR postgr*) (waterm^2 OR waterm*)");
  assert.equal(buildSearchQuery("-wirel"), "-(wirel^2 OR wirel*)");
  // Short words (<= 3 chars) stay exact
  assert.equal(buildSearchQuery("sso"), "sso");
  assert.equal(buildSearchQuery("vpn"), "vpn");
  // Pure numbers and ISO dates are NOT wildcard-expanded
  assert.equal(buildSearchQuery("2026"), "2026");
  assert.equal(buildSearchQuery("2026-04-15"), "2026-04-15");
  // Quoted phrases, boolean operators, explicit wildcards, and field queries stay intact
  assert.equal(buildSearchQuery('"PostgreSQL sync" AND postgr'), '"PostgreSQL sync" AND (postgr^2 OR postgr*)');
  assert.equal(buildSearchQuery("dim_brand:Sony postgr*"), "dim_brand:Sony postgr*");
  // Synonyms still expand properly
  assert.equal(buildSearchQuery("anc", { anc: "noise cancelling" }), '("anc" OR "noise cancelling")');
  // Boundary length: 3 chars stays exact, 4 chars expands; accented words supported
  assert.equal(buildSearchQuery("pos"), "pos");
  assert.equal(buildSearchQuery("post"), "(post^2 OR post*)");
  assert.equal(buildSearchQuery("geïndex"), "(geïndex^2 OR geïndex*)");
});

test("compileSolrQuery and buildCsvExportParams apply schema txt_* qf and partial-word expansion consistently", () => {
  const schemaFields = [
    { name: "txt_title", group: "text" },
    { name: "txt_notes", group: "text" },
    { name: "num_revenue", group: "num" },
    { name: "dt_order_date", group: "date" },
  ];
  const state = createInitialState(sampleDashboard, { q: "postgr" });
  const { solrPayload } = compileSolrQuery(sampleDashboard, state, schemaFields);

  assert.equal(solrPayload.query, "(postgr^2 OR postgr*)");
  assert.ok(solrPayload.params.qf.includes("txt_title^3"));
  assert.ok(solrPayload.params.qf.includes("txt_notes"));
  assert.ok(!solrPayload.params.qf.includes("num_revenue"));
  assert.ok(!solrPayload.params.qf.includes("dt_order_date"));

  const csvParams = buildCsvExportParams(sampleDashboard, state, 100, schemaFields);
  assert.equal(csvParams.get("q"), "(postgr^2 OR postgr*)");
  assert.equal(csvParams.get("qf"), solrPayload.params.qf);
});

test("count(), count(1), and count(<field>) compile to native Solr facets and parse cleanly", () => {
  assert.equal(compileMetricExpr("count()").kind, "global_count");
  assert.equal(compileMetricExpr("count(1)").kind, "global_count");
  assert.deepEqual(compileMetricExpr("count(num_actual)"), {
    kind: "scalar",
    solrFacet: "countvals(num_actual)",
    isAdditive: true,
  });
  assert.deepEqual(compileMetricExpr("count(txt_description)"), {
    kind: "query_count",
    solrFacet: { type: "query", q: "txt_description:[* TO *]" },
    isAdditive: true,
  });

  const finDash = {
    id: "fin",
    kpis: [
      { id: "all_docs", label: "All", expr: "count(1)", format: "integer" },
      { id: "tx_cnt", label: "Transactions", expr: "count(num_actual)", format: "integer" },
      { id: "memo_cnt", label: "With Memo", expr: "count(txt_description)", format: "integer" },
      { id: "avg_tx", label: "Avg Tx", derived: "sum(num_actual) / count(num_actual)", format: "currency" },
    ],
    facets: [],
    charts: [
      {
        id: "by_dept",
        type: "bar",
        facet: { field: "dim_department", type: "terms", limit: 5 },
        metrics: [
          { id: "actuals", expr: "sum(num_actual)", format: "currency" },
          { id: "tx_cnt", expr: "count(num_actual)", format: "integer" },
        ],
      },
    ],
    pivots: [],
    records_table: { columns: [] },
  };

  const state = createInitialState(finDash, { filters: { dim_entity: ["EU BV"] } });
  const { solrPayload, derivedMap } = compileSolrQuery(finDash, state);

  assert.equal(solrPayload.facet.kpi_all_docs, undefined);
  assert.equal(solrPayload.facet.kpi_tx_cnt, "countvals(num_actual)");
  assert.deepEqual(solrPayload.facet.kpi_memo_cnt, { type: "query", q: "txt_description:[* TO *]" });
  assert.equal(solrPayload.facet.kpi_avg_tx__l, "sum(num_actual)");
  assert.equal(solrPayload.facet.kpi_avg_tx__r, "countvals(num_actual)");
  assert.equal(solrPayload.facet.__baseline.facet.kpi_tx_cnt, "countvals(num_actual)");
  assert.equal(solrPayload.facet.c_by_dept.facet.tx_cnt, "countvals(num_actual)");

  const parsed = parseSolrResponse(
    finDash,
    {
      response: { numFound: 120, docs: [] },
      facets: {
        kpi_tx_cnt: 100,
        kpi_memo_cnt: { count: 95 },
        kpi_avg_tx__l: 25000,
        kpi_avg_tx__r: 100,
        __baseline: { count: 240, kpi_tx_cnt: 200, kpi_memo_cnt: { count: 190 } },
        c_by_dept: { buckets: [{ val: "Engineering", count: 60, actuals: 15000, tx_cnt: 50 }] },
      },
    },
    derivedMap,
    state,
    { currency: "EUR", locale: "en-US" }
  );

  assert.equal(parsed.kpis[0].value, 120);
  assert.equal(parsed.kpis[0].shareOfTotal, 0.5);
  assert.equal(parsed.kpis[1].value, 100);
  assert.equal(parsed.kpis[1].shareOfTotal, 0.5);
  assert.equal(parsed.kpis[2].value, 95);
  assert.equal(parsed.kpis[3].value, 250);
  assert.equal(parsed.charts[0].buckets[0].metrics.tx_cnt, 50);
});

test("multi-fact scoped filter rewriting and hierarchy ancestor fallback keep coarser facts at conformed grain", () => {
  const factMap = {
    allFacts: ["actuals", "budget"],
    fieldOwners: {
      dim_department: ["actuals", "budget"],
      dim_entity: ["actuals", "budget"],
      dt_month: ["actuals", "budget"],
      dim_vendor: ["actuals"],
      dt_day: ["actuals"],
      dim_budget_version: ["budget"],
      hier_org: ["actuals", "budget"],
      hier_period: ["actuals", "budget"],
    },
    hierMaxDepth: {
      hier_org: { actuals: 2, budget: 1 },
      hier_period: { actuals: 3, budget: 2 },
    },
  };

  const dash = {
    id: "fin",
    kpis: [],
    facets: [
      { field: "dim_department" },
      { field: "dim_vendor" },
      { field: "hier_org", type: "hierarchy" },
      { field: "dt_day", type: "date_range" },
    ],
    charts: [],
    pivots: [],
    records_table: { columns: [] },
  };

  const state = createInitialState(dash, {
    filters: { dim_department: ["Engineering"], dim_vendor: ["AWS"] },
    hierFilter: { hier_org: "2/Technology/Engineering/Platform" },
    rangeFilters: { dt_day: { start: "2026-04-01T00:00:00Z", end: "2026-04-30T23:59:59Z", inclusive: true } },
  });

  const { solrPayload } = compileSolrQuery(dash, state, [], factMap);
  const fqs = solrPayload.params.fq;

  assert.ok(fqs.includes('{!tag=dim_department}dim_department:("Engineering")'));
  assert.ok(fqs.includes('{!tag=dim_vendor}(dim_vendor:("AWS") OR (*:* -dim_fact_type:("actuals")))'));
  assert.ok(
    fqs.includes('{!tag=dt_day}(dt_day:[2026-04-01T00:00:00Z TO 2026-04-30T23:59:59Z] OR (*:* -dim_fact_type:("actuals")))')
  );
  assert.ok(
    fqs.includes(
      '{!tag=hier_org}(hier_org:"2/Technology/Engineering/Platform" OR (dim_fact_type:("budget") AND hier_org:"1/Technology/Engineering"))'
    )
  );

  assert.equal(describeFilterScope("dim_department", factMap), null);
  assert.deepEqual(describeFilterScope("dim_vendor", factMap), { kind: "fact_subset", facts: ["actuals"] });
  assert.deepEqual(describeFilterScope("hier_org", factMap, "2/Technology/Engineering/Platform"), {
    kind: "hier_pinned",
    facts: ["budget"],
    parentLabel: "Technology › Engineering",
  });
  assert.equal(describeFilterScope("hier_org", factMap, "1/Technology/Engineering"), null);
});

test("multi-select hierarchy supports sibling/cross-branch selection, ancestor/descendant dedupe, excludeTags, and multi-fact parent pinning", () => {
  // 1. toggleHierPath sibling selection, cross-branch selection, parent/child dedupe, and deselect
  let sel = toggleHierPath([], "0/Electronics");
  assert.deepEqual(sel, ["0/Electronics"]);
  sel = toggleHierPath(sel, "0/Home");
  assert.deepEqual(sel, ["0/Electronics", "0/Home"]);

  // Selecting child under Electronics narrows Electronics -> Audio while keeping Home
  sel = toggleHierPath(sel, "1/Electronics/Audio");
  assert.deepEqual(sel, ["0/Home", "1/Electronics/Audio"]);
  assert.equal(isHierDescendantSelected(sel, "0/Electronics"), true);
  assert.equal(isHierDescendantSelected(sel, "0/Home"), false);

  // Adding a sibling under Electronics keeps both Audio and Laptops + Home
  sel = toggleHierPath(sel, "1/Electronics/Laptops");
  assert.deepEqual(sel, ["0/Home", "1/Electronics/Audio", "1/Electronics/Laptops"]);

  // Selecting parent Electronics removes both Electronics descendants (Audio & Laptops)
  sel = toggleHierPath(sel, "0/Electronics");
  assert.deepEqual(sel, ["0/Home", "0/Electronics"]);

  // Clicking an already-selected node deselects it
  sel = toggleHierPath(sel, "0/Home");
  assert.deepEqual(sel, ["0/Electronics"]);
  assert.deepEqual(normalizeHierPaths("0/Electronics"), ["0/Electronics"]);

  // 2. Multi-fact ancestor pinning with multiple selected leaf paths across branches
  const factMap = {
    allFacts: ["actuals", "budget"],
    fieldOwners: { hier_org: ["actuals", "budget"] },
    hierMaxDepth: { hier_org: { actuals: 2, budget: 1 } },
  };
  const dash = {
    id: "fin",
    kpis: [],
    facets: [{ field: "hier_org", type: "hierarchy" }],
    charts: [],
    pivots: [],
    records_table: { columns: [] },
  };
  const state = createInitialState(dash, {
    hierFilter: { hier_org: ["2/Technology/Engineering/Platform", "2/Commercial/Sales/Enterprise"] },
    hierBrowse: { hier_org: "1/Technology/Engineering" },
  });
  const { solrPayload } = compileSolrQuery(dash, state, [], factMap);
  assert.equal(solrPayload.facet.f_hier_org.prefix, "2/Technology/Engineering/");
  assert.deepEqual(solrPayload.facet.f_hier_org.domain, { excludeTags: "hier_org" });
  assert.ok(
    solrPayload.params.fq.includes(
      '{!tag=hier_org}(hier_org:("2/Technology/Engineering/Platform" OR "2/Commercial/Sales/Enterprise") OR (dim_fact_type:("budget") AND hier_org:("1/Technology/Engineering" OR "1/Commercial/Sales")))'
    )
  );
  assert.deepEqual(
    describeFilterScope("hier_org", factMap, ["2/Technology/Engineering/Platform", "2/Commercial/Sales/Enterprise"]),
    {
      kind: "hier_pinned",
      facts: ["budget"],
      parentLabel: "Technology › Engineering, Commercial › Sales",
    }
  );
});
