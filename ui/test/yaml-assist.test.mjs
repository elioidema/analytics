import test from "node:test";
import assert from "node:assert/strict";
import { parseYamlText } from "../js/discovery.js";
import {
  getYamlAutocompleteContext,
  applyYamlAutocomplete,
  findAddableSections,
  insertSectionItem,
} from "../js/yaml-assist.js";

test("autocomplete on currency: EUR shows EUR and USD (all currency options) and replaces cleanly", () => {
  const yaml = "id: sales\ncurrency: EUR\nlanguage: nl\n";
  const cursorAtEndOfEur = yaml.indexOf("EUR") + 3;
  const ctx = getYamlAutocompleteContext(yaml, cursorAtEndOfEur, { mode: "dashboard" });

  assert.ok(ctx, "Expected autocomplete context for currency: EUR");
  assert.equal(ctx.key, "currency");
  assert.equal(ctx.exactMatch, "EUR");
  assert.ok(ctx.options.includes("EUR"));
  assert.ok(ctx.options.includes("USD"));

  const applied = applyYamlAutocomplete(yaml, ctx, "USD");
  assert.equal(applied.nextText, "id: sales\ncurrency: USD\nlanguage: nl\n");
  assert.equal(applied.nextText.slice(applied.nextCursorPos - 3, applied.nextCursorPos), "USD");
});

test("autocomplete filters partial values on metric_format and format (including inline flow objects)", () => {
  const yaml = [
    "facets:",
    "  - field: dim_brand",
    "    metric_format: cur",
    "kpis:",
    "  - { id: rev, label: Rev, expr: \"sum(num_rev)\", format: per }",
  ].join("\n");

  const metricFmtCursor = yaml.indexOf("cur") + 3;
  const ctx1 = getYamlAutocompleteContext(yaml, metricFmtCursor, { mode: "dashboard" });
  assert.ok(ctx1);
  assert.equal(ctx1.key, "metric_format");
  assert.deepEqual(ctx1.options, ["currency", "currency_full"]);

  const applied1 = applyYamlAutocomplete(yaml, ctx1, "currency_full");
  assert.ok(applied1.nextText.includes("metric_format: currency_full"));

  const flowFmtCursor = yaml.indexOf("per }") + 3;
  const ctx2 = getYamlAutocompleteContext(yaml, flowFmtCursor, { mode: "dashboard" });
  assert.ok(ctx2);
  assert.equal(ctx2.key, "format");
  assert.deepEqual(ctx2.options, ["percent"]);

  const applied2 = applyYamlAutocomplete(yaml, ctx2, "percent");
  assert.ok(applied2.nextText.includes("format: percent }"));
});

test("autocomplete disambiguates context-aware type, sort_by, multi_select, and chart facet type", () => {
  const yaml = [
    "facets:",
    "  - field: hier_category",
    "    type: hierarchy",
    "    multi_select: ",
    "    sort_by: metric_desc",
    "charts:",
    "  - id: trend",
    "    type: line",
    "    facet:",
    "      field: dt_order_date",
    "      type: date_range",
    "      gap: ",
    "  - id: inline_chart",
    "    facet: { field: dim_brand, type: terms }",
    "  - type: newline",
  ].join("\n");

  // Facet type
  const facetTypeCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("hierarchy") + 2, { mode: "dashboard" });
  assert.deepEqual(facetTypeCtx.options, ["terms", "hierarchy", "range", "date_range"]);

  // Facet multi_select (empty after space)
  const multiCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("multi_select: ") + "multi_select: ".length, { mode: "dashboard" });
  assert.deepEqual(multiCtx.options, ["OR", "AND"]);

  // Facet sort_by
  const sortCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("metric_desc") + 4, { mode: "dashboard" });
  assert.deepEqual(sortCtx.options, ["metric_desc", "count_desc"]);

  // Chart type
  const chartTypeCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("type: line") + 8, { mode: "dashboard" });
  assert.ok(chartTypeCtx.options.includes("stacked_bar"));
  assert.ok(chartTypeCtx.options.includes("newline"));
  assert.ok(!chartTypeCtx.options.includes("hierarchy"));

  // Nested chart.facet.type (block)
  const nestedFacetTypeCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("date_range") + 5, { mode: "dashboard" });
  assert.deepEqual(nestedFacetTypeCtx.options, ["terms", "date_range", "range"]);

  // Date range gap quotes automatically on apply
  const gapPos = yaml.indexOf("gap: ") + "gap: ".length;
  const gapCtx = getYamlAutocompleteContext(yaml, gapPos, { mode: "dashboard" });
  assert.ok(gapCtx.options.includes("+1MONTH"));
  const appliedGap = applyYamlAutocomplete(yaml, gapCtx, "+1MONTH");
  assert.ok(appliedGap.nextText.includes('gap: "+1MONTH"'));

  // Nested chart.facet.type (inline flow)
  const inlineFacetTypeCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("type: terms") + 9, { mode: "dashboard" });
  assert.deepEqual(inlineFacetTypeCtx.options, ["terms", "date_range", "range"]);

  // Newline chart item `- type: newline`
  const newlineCtx = getYamlAutocompleteContext(yaml, yaml.indexOf("newline") + 3, { mode: "dashboard" });
  assert.ok(newlineCtx.options.includes("newline"));
  assert.ok(newlineCtx.options.includes("bar"));
});

test("autocomplete supports component mode, flow.yaml mode, and ignores free-text keys or comments", () => {
  const facetSnippet = "field: dim_brand\ntype: terms\nlabel: Brand\n";
  const ctxFacet = getYamlAutocompleteContext(facetSnippet, facetSnippet.indexOf("terms") + 2, {
    mode: "component",
    section: "facets",
  });
  assert.deepEqual(ctxFacet.options, ["terms", "hierarchy", "range", "date_range"]);

  // Free-text key `label` must not trigger autocomplete
  const ctxLabel = getYamlAutocompleteContext(facetSnippet, facetSnippet.indexOf("Brand") + 3, {
    mode: "component",
    section: "facets",
  });
  assert.equal(ctxLabel, null);

  // Cursor on key name before ':' must not trigger autocomplete
  const ctxKey = getYamlAutocompleteContext(facetSnippet, facetSnippet.indexOf("type") + 2, {
    mode: "component",
    section: "facets",
  });
  assert.equal(ctxKey, null);

  // flow.yaml mode
  const flowYaml = "mode: swap\nskip_bad_rows: false\ncsv:\n  delimiter: \",\"\n";
  const ctxFlowMode = getYamlAutocompleteContext(flowYaml, flowYaml.indexOf("swap") + 2, { mode: "flow" });
  assert.deepEqual(ctxFlowMode.options, ["replace", "replace_fact", "swap", "upsert"]);

  const ctxFlowBool = getYamlAutocompleteContext(flowYaml, flowYaml.indexOf("false") + 2, { mode: "flow" });
  assert.deepEqual(ctxFlowBool.options, ["true", "false"]);
});

test("findAddableSections locates section end lines and insertSectionItem appends valid YAML inline", () => {
  const yaml = [
    "id: demo",
    "currency: EUR",
    "kpis:",
    "  - id: orders",
    "    label: Orders",
    "    expr: count()",
    "    format: integer",
    "facets:",
    "  - field: dim_brand",
    "    label: Brand",
    "charts:",
    "  - id: c1",
    "    type: bar",
    "pivots: []",
    "records_table:",
    "  page_size: 25",
    "  columns:",
    "    - field: txt_title",
    "      label: Title",
  ].join("\n");

  const sections = findAddableSections(yaml, { mode: "dashboard" });
  assert.deepEqual(
    sections.map((s) => [s.section, s.endLine, s.isEmptyArray]),
    [
      ["kpis", 6, false],
      ["facets", 9, false],
      ["charts", 12, false],
      ["pivots", 13, true],
      ["columns", 18, false],
    ]
  );

  const schemaFields = [
    { name: "dim_region", group: "dim" },
    { name: "dim_channel", group: "dim" },
    { name: "num_revenue", group: "num" },
    { name: "dt_order_date", group: "date" },
  ];

  // Insert into non-empty facets section
  const facetsSec = sections.find((s) => s.section === "facets");
  const afterFacet = insertSectionItem(yaml, facetsSec, schemaFields);
  const parsedAfterFacet = parseYamlText(afterFacet.nextText);
  assert.equal(parsedAfterFacet.facets.length, 2);
  assert.equal(parsedAfterFacet.facets[1].field, "dim_region");

  // Insert into empty `pivots: []` section
  const pivotsSec = sections.find((s) => s.section === "pivots");
  const afterPivot = insertSectionItem(yaml, pivotsSec, schemaFields);
  const parsedAfterPivot = parseYamlText(afterPivot.nextText);
  assert.equal(parsedAfterPivot.pivots.length, 1);
  assert.equal(parsedAfterPivot.pivots[0].rows.field, "dim_region");
  assert.equal(parsedAfterPivot.pivots[0].cols.field, "dim_channel");

  // Component mode for root KPI list
  const kpisOnly = "- id: k1\n  label: K1\n  expr: count()\n  format: integer\n";
  const kpiSections = findAddableSections(kpisOnly, { mode: "component", section: "kpis" });
  assert.equal(kpiSections.length, 1);
  assert.equal(kpiSections[0].endLine, 3);
  const afterKpi = insertSectionItem(kpisOnly, kpiSections[0], schemaFields);
  const parsedKpis = parseYamlText(afterKpi.nextText);
  assert.equal(parsedKpis.length, 2);
});

test("autocomplete handles missing space after colon, quotes, inline comments, and nested flow objects", () => {
  // Missing space immediately after colon inserts leading space
  const noSpace = "currency:\n";
  const ctxNoSpace = getYamlAutocompleteContext(noSpace, "currency:".length, { mode: "dashboard" });
  assert.ok(ctxNoSpace);
  assert.equal(ctxNoSpace.needsLeadingSpace, true);
  assert.equal(applyYamlAutocomplete(noSpace, ctxNoSpace, "EUR").nextText, "currency: EUR\n");

  // Double and single quotes are preserved on replacement
  const quoted = "currency: \"EUR\"\nlocale: 'nl-NL'\n";
  const ctxDq = getYamlAutocompleteContext(quoted, quoted.indexOf("EUR") + 1, { mode: "dashboard" });
  assert.equal(ctxDq.quoteChar, '"');
  assert.equal(applyYamlAutocomplete(quoted, ctxDq, "USD").nextText, "currency: \"USD\"\nlocale: 'nl-NL'\n");

  const ctxSq = getYamlAutocompleteContext(quoted, quoted.indexOf("nl-NL") + 2, { mode: "dashboard" });
  assert.equal(ctxSq.quoteChar, "'");
  assert.equal(applyYamlAutocomplete(quoted, ctxSq, "en-US").nextText, "currency: \"EUR\"\nlocale: 'en-US'\n");

  // Inline comments are preserved when editing value, and cursor inside comment returns null
  const withComment = "currency: EUR  # dashboard default\n";
  const ctxVal = getYamlAutocompleteContext(withComment, withComment.indexOf("EUR") + 2, { mode: "dashboard" });
  assert.ok(ctxVal);
  assert.equal(applyYamlAutocomplete(withComment, ctxVal, "GBP").nextText, "currency: GBP  # dashboard default\n");

  const ctxInComment = getYamlAutocompleteContext(withComment, withComment.indexOf("default"), { mode: "dashboard" });
  assert.equal(ctxInComment, null);

  // Nested flow objects with closed sibling objects before the cursor
  const nestedFlow = '  - { id: p1, filters: { dim_brand: ["Sony"] }, rangeFilters: { num_price: { start: 100, inclusive: true } }, format: cur }';
  const ctxInclusive = getYamlAutocompleteContext(nestedFlow, nestedFlow.indexOf("true") + 2, { mode: "dashboard" });
  assert.ok(ctxInclusive);
  assert.equal(ctxInclusive.key, "inclusive");
  assert.deepEqual(ctxInclusive.options, ["true", "false"]);

  const ctxOuterAfterSibling = getYamlAutocompleteContext(nestedFlow, nestedFlow.indexOf("cur }") + 2, { mode: "dashboard" });
  assert.ok(ctxOuterAfterSibling);
  assert.equal(ctxOuterAfterSibling.key, "format");
  assert.deepEqual(ctxOuterAfterSibling.options, ["currency", "currency_full"]);
});

test("autocomplete respects prefix-first ordering, numeric range gap exclusion, chart sort_by exclusion, and 0-indent lists", () => {
  // Prefix matches appear before substring matches (`bar` before `horizontal_bar` / `stacked_bar`)
  const partialChart = "charts:\n- id: c1\n  type: bar\n";
  const ctx0Indent = getYamlAutocompleteContext(partialChart, partialChart.indexOf("bar") + 3, { mode: "dashboard" });
  assert.ok(ctx0Indent);
  assert.equal(ctx0Indent.exactMatch, "bar");
  assert.ok(ctx0Indent.options.includes("stacked_bar"));

  const partialSubstr = "charts:\n  - id: c1\n    type: ar\n";
  const ctxSubstr = getYamlAutocompleteContext(partialSubstr, partialSubstr.indexOf("type: ar") + "type: ar".length, { mode: "dashboard" });
  assert.ok(ctxSubstr);
  assert.ok(ctxSubstr.options.includes("bar"));
  assert.ok(ctxSubstr.options.includes("stacked_area"));

  // Prefix matches appear before substring matches (`range` before `date_range` when typing `ran`)
  const prefixOrderYaml = "facets:\n  - field: dt_order_date\n    type: ran\n";
  const ctxPrefixOrder = getYamlAutocompleteContext(
    prefixOrderYaml,
    prefixOrderYaml.indexOf("type: ran") + "type: ran".length,
    { mode: "dashboard" }
  );
  assert.deepEqual(ctxPrefixOrder.options, ["range", "date_range"]);

  // Non-matching partial returns null
  const nonMatch = "currency: ZZZ\n";
  assert.equal(getYamlAutocompleteContext(nonMatch, nonMatch.indexOf("ZZZ") + 3, { mode: "dashboard" }), null);

  // Numeric range `gap` must NOT suggest date_range gaps
  const numRange = "facets:\n  - field: num_price\n    type: range\n    gap: 500\n";
  assert.equal(getYamlAutocompleteContext(numRange, numRange.indexOf("500") + 2, { mode: "dashboard" }), null);

  // Chart facet `sort_by` accepts custom expressions and must NOT lock to facet sort_by enums
  const chartSort = "charts:\n  - id: c1\n    facet:\n      field: dim_brand\n      sort_by: rev\n";
  assert.equal(getYamlAutocompleteContext(chartSort, chartSort.indexOf("rev") + 2, { mode: "dashboard" }), null);

  // Language, yAxisIndex, and flow.yaml charset / delimiter options
  const misc = "language: en\ncharts:\n  - id: c1\n    metrics:\n      - { id: m1, yAxisIndex: 1 }\n";
  assert.deepEqual(
    getYamlAutocompleteContext(misc, misc.indexOf("en") + 2, { mode: "dashboard" }).options,
    ["en", "nl"]
  );
  assert.deepEqual(
    getYamlAutocompleteContext(misc, misc.indexOf("1 }") + 1, { mode: "dashboard" }).options,
    ["0", "1"]
  );

  const flowCharset = "csv:\n  charset: UTF-8\n  delimiter: \",\"\n";
  assert.ok(
    getYamlAutocompleteContext(flowCharset, flowCharset.indexOf("UTF-8") + 3, { mode: "flow" }).options.includes("ISO-8859-1")
  );
  const delimCtx = getYamlAutocompleteContext(flowCharset, flowCharset.indexOf('","') + 1, { mode: "flow" });
  assert.ok(delimCtx.options.includes(";"));
  assert.equal(applyYamlAutocomplete(flowCharset, delimCtx, ";").nextText, 'csv:\n  charset: UTF-8\n  delimiter: ";"\n');
});

test("findAddableSections and insertSectionItem cover trailing comments, empty sections, component modes, and flow exclusion", () => {
  const schemaFields = [
    { name: "dim_brand", group: "dim" },
    { name: "dim_region", group: "dim" },
    { name: "num_revenue", group: "num" },
    { name: "dt_order_date", group: "date" },
  ];

  // Trailing blank lines & comments must not push endLine beyond the last real content line
  const withComments = [
    "presets:",
    "  - id: p1",
    "    label: One",
    "  # trailing comment",
    "",
    "facets:",
    "charts:",
    "  - id: c1",
    "    type: bar",
  ].join("\n");

  const secs = findAddableSections(withComments, { mode: "dashboard" });
  assert.deepEqual(
    secs.map((s) => [s.section, s.endLine]),
    [
      ["presets", 2],
      ["facets", 5],
      ["charts", 8],
    ]
  );

  // Inserting into empty keyed section (`facets:` with no items) produces valid YAML
  const facetsRes = insertSectionItem(withComments, secs[1], schemaFields);
  const parsedFacets = parseYamlText(facetsRes.nextText);
  assert.equal(parsedFacets.facets.length, 1);
  assert.equal(parsedFacets.presets.length, 1);
  assert.equal(parsedFacets.charts.length, 1);

  // Inserting into presets and charts produces valid YAML
  const presetsRes = insertSectionItem(withComments, secs[0], schemaFields);
  assert.equal(parseYamlText(presetsRes.nextText).presets.length, 2);

  const chartsRes = insertSectionItem(withComments, secs[2], schemaFields);
  assert.equal(parseYamlText(chartsRes.nextText).charts.length, 2);

  // Component mode: records_table detects columns and appends a valid column
  const rtYaml = "page_size: 25\ncolumns:\n  - field: txt_title\n    label: Title\n";
  const rtSecs = findAddableSections(rtYaml, { mode: "component", section: "records_table" });
  assert.equal(rtSecs.length, 1);
  assert.equal(rtSecs[0].section, "columns");
  assert.equal(rtSecs[0].endLine, 3);
  const afterCol = insertSectionItem(rtYaml, rtSecs[0], schemaFields);
  assert.equal(parseYamlText(afterCol.nextText).columns.length, 2);

  // Component mode: empty `[]` root list for presets
  const emptyPresets = "[]\n";
  const emptyPresetSecs = findAddableSections(emptyPresets, { mode: "component", section: "presets" });
  assert.equal(emptyPresetSecs.length, 1);
  assert.equal(emptyPresetSecs[0].isEmptyArray, true);
  assert.equal(parseYamlText(insertSectionItem(emptyPresets, emptyPresetSecs[0], schemaFields).nextText).length, 1);

  // flow.yaml never shows inline section add buttons
  assert.deepEqual(findAddableSections("mode: swap\nmapping:\n  id: col_id\n", { mode: "flow" }), []);
});

test("autocomplete suggests indexed fields for field:, fields: arrays/lists, expressions, sort, and preset filters", () => {
  const schemaFields = [
    { name: "dim_brand", group: "dim", type: "string" },
    { name: "dim_region", group: "dim", type: "string" },
    { name: "hier_category", group: "hier", type: "string" },
    { name: "num_price", group: "num", type: "pdouble" },
    { name: "num_revenue", group: "num", type: "pdouble" },
    { name: "dt_order_date", group: "date", type: "pdate" },
    { name: "txt_title", group: "text", type: "text_general" },
    { name: "rollup_id", group: "key", type: "string" },
  ];

  const yaml = [
    "default_search:",
    '  fields: ["txt_title^3", "_text_"]',
    "default_rollup:",
    "  field: rollup_id",
    '  sort: "num_revenue desc"',
    "presets:",
    '  - { id: p1, filters: { dim_brand: ["Sony"] }, hierFilter: { hier_category: "0/Tech" } }',
    "kpis:",
    '  - { id: rev, expr: "sum(num_revenue)", format: currency }',
    '  - { id: p95, expr: "percentile(num_price, 95)", format: currency }',
    '  - { id: uniq, expr: "distinct(dim_brand)", format: integer }',
    '  - { id: margin, derived: "sum(num_price) / sum(num_rev)", format: percent }',
    '  - { id: cnt, expr: "count()", format: integer }',
    "facets:",
    "  - field: hier_category",
    "    type: hierarchy",
    "  - field: dt_order_date",
    "    type: date_range",
    "  - field: num_price",
    "    type: range",
    "  - field: dim_brand",
    '    metric: "sum()"',
    "records_table:",
    '  default_sort: "num_revenue desc"',
    "  columns:",
    "    - { field: txt_title, label: Product }",
  ].join("\n");

  const target = { mode: "dashboard" };

  // 1. `default_search.fields` inline array preserves quotes and `^3` boost
  const ctxSearchField = getYamlAutocompleteContext(yaml, yaml.indexOf("txt_title^3") + 4, target, schemaFields);
  assert.ok(ctxSearchField);
  assert.equal(ctxSearchField.kind, "field");
  assert.equal(ctxSearchField.options[0], "_text_");
  assert.ok(ctxSearchField.options.includes("txt_title"));
  assert.equal(ctxSearchField.optionMeta.txt_title.group, "text");
  const replacedSearch = applyYamlAutocomplete(yaml, ctxSearchField, "dim_brand");
  assert.ok(replacedSearch.nextText.includes('fields: ["dim_brand^3", "_text_"]'));

  // 2. `default_rollup.field` prioritizes key fields (`rollup_id`)
  const ctxRollupField = getYamlAutocompleteContext(yaml, yaml.indexOf("rollup_id") + 4, target, schemaFields);
  assert.equal(ctxRollupField.options[0], "rollup_id");

  // 3. `default_sort` offers fields in first token (preserving ` desc`) and `desc`/`asc` in second token
  const defSortIdx = yaml.indexOf('default_sort: "num_revenue desc"');
  const ctxSortField = getYamlAutocompleteContext(yaml, defSortIdx + 'default_sort: "num_rev'.length, target, schemaFields);
  assert.equal(ctxSortField.kind, "field");
  assert.ok(ctxSortField.options.includes("score"));
  assert.equal(ctxSortField.exactMatch, "num_revenue");
  const replacedSort = applyYamlAutocomplete(yaml, ctxSortField, "dt_order_date");
  assert.ok(replacedSort.nextText.includes('default_sort: "dt_order_date desc"'));

  const ctxSortDir = getYamlAutocompleteContext(yaml, defSortIdx + 'default_sort: "num_revenue de'.length, target, schemaFields);
  assert.equal(ctxSortDir.kind, "enum");
  assert.deepEqual(ctxSortDir.options, ["desc", "asc"]);
  assert.ok(applyYamlAutocomplete(yaml, ctxSortDir, "asc").nextText.includes('default_sort: "num_revenue asc"'));

  // 4. `presets` inline `filters` and `hierFilter` keys
  const ctxPresetFilter = getYamlAutocompleteContext(yaml, yaml.indexOf("dim_brand: [") + 4, target, schemaFields);
  assert.equal(ctxPresetFilter.kind, "field");
  assert.equal(ctxPresetFilter.options[0], "dim_brand");
  assert.ok(applyYamlAutocomplete(yaml, ctxPresetFilter, "dim_region").nextText.includes('filters: { dim_region: ["Sony"] }'));

  const ctxPresetHier = getYamlAutocompleteContext(yaml, yaml.indexOf("hier_category: \"0/Tech\"") + 4, target, schemaFields);
  assert.equal(ctxPresetHier.options[0], "hier_category");

  // 5. `expr:` / `derived:` / `metric:` inside aggregation parentheses
  const ctxSum = getYamlAutocompleteContext(yaml, yaml.indexOf("sum(num_revenue)") + 8, target, schemaFields);
  assert.equal(ctxSum.kind, "field");
  assert.equal(ctxSum.exactMatch, "num_revenue");
  assert.equal(ctxSum.optionMeta[ctxSum.options[0]].group, "num");
  assert.ok(applyYamlAutocomplete(yaml, ctxSum, "num_price").nextText.includes('expr: "sum(num_price)"'));

  // `percentile(num_price, 95)`: field token replaces before `, 95`, while `95` does NOT trigger
  const pctIdx = yaml.indexOf("percentile(num_price, 95)");
  const ctxPctField = getYamlAutocompleteContext(yaml, pctIdx + "percentile(num_".length, target, schemaFields);
  assert.ok(ctxPctField);
  assert.ok(applyYamlAutocomplete(yaml, ctxPctField, "num_revenue").nextText.includes('expr: "percentile(num_revenue, 95)"'));
  assert.equal(getYamlAutocompleteContext(yaml, pctIdx + "percentile(num_price, 95".length, target, schemaFields), null);

  // `distinct(...)` prioritizes dim/key/hier fields
  const ctxDistinct = getYamlAutocompleteContext(yaml, yaml.indexOf("distinct(dim_brand)") + 12, target, schemaFields);
  assert.equal(ctxDistinct.optionMeta[ctxDistinct.options[0]].group, "dim");

  // `derived:` second call partial filter `sum(num_rev)`
  const ctxDerivedSecond = getYamlAutocompleteContext(yaml, yaml.indexOf("sum(num_rev)") + "sum(num_rev".length, target, schemaFields);
  assert.deepEqual(ctxDerivedSecond.options, ["num_revenue"]);
  assert.ok(applyYamlAutocomplete(yaml, ctxDerivedSecond, "num_revenue").nextText.includes('derived: "sum(num_price) / sum(num_revenue)"'));

  // `count()` suggests `1` (global count) and indexed fields for non-null field counting
  const ctxCount = getYamlAutocompleteContext(yaml, yaml.indexOf("count()") + "count(".length, target, schemaFields);
  assert.ok(ctxCount);
  assert.equal(ctxCount.kind, "field");
  assert.equal(ctxCount.options[0], "1");
  assert.ok(ctxCount.options.includes("num_revenue"));

  // Empty `metric: "sum()"` shows all fields with `num` first
  const ctxEmptySum = getYamlAutocompleteContext(yaml, yaml.indexOf('metric: "sum()"') + 'metric: "sum('.length, target, schemaFields);
  assert.equal(ctxEmptySum.kind, "field");
  assert.equal(ctxEmptySum.optionMeta[ctxEmptySum.options[0]].group, "num");
  assert.ok(applyYamlAutocomplete(yaml, ctxEmptySum, "num_revenue").nextText.includes('metric: "sum(num_revenue)"'));

  // 6. Sibling `type:` prioritizes matching group on `field:`
  const ctxHierFacet = getYamlAutocompleteContext(yaml, yaml.indexOf("  - field: hier_category") + 15, target, schemaFields);
  assert.equal(ctxHierFacet.options[0], "hier_category");

  const ctxDateFacet = getYamlAutocompleteContext(yaml, yaml.indexOf("  - field: dt_order_date") + 15, target, schemaFields);
  assert.equal(ctxDateFacet.options[0], "dt_order_date");

  const ctxRangeFacet = getYamlAutocompleteContext(yaml, yaml.indexOf("  - field: num_price") + 15, target, schemaFields);
  assert.equal(ctxRangeFacet.optionMeta[ctxRangeFacet.options[0]].group, "num");

  // 7. Block list under `fields:`
  const blockFields = "default_search:\n  fields:\n    - txt_ti\n";
  const ctxBlockField = getYamlAutocompleteContext(blockFields, blockFields.indexOf("txt_ti") + 6, target, schemaFields);
  assert.deepEqual(ctxBlockField.options, ["txt_title"]);
  assert.equal(applyYamlAutocomplete(blockFields, ctxBlockField, "txt_title").nextText, "default_search:\n  fields:\n    - txt_title\n");
});
