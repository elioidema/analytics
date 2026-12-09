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
  assert.deepEqual(ctxFlowMode.options, ["replace", "swap", "upsert"]);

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
