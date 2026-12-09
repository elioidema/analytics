import test from "node:test";
import assert from "node:assert/strict";
import { readUrlState, writeUrlState } from "../js/state.js";

test("readUrlState and writeUrlState round-trip project, dashboard, and compact navState", () => {
  const calls = [];
  globalThis.window = {
    location: { pathname: "/", search: "" },
    history: {
      pushState(_s, _t, url) {
        calls.push({ kind: "push", url });
        globalThis.window.location.search = url.includes("?") ? url.slice(url.indexOf("?")) : "";
      },
      replaceState(_s, _t, url) {
        calls.push({ kind: "replace", url });
        globalThis.window.location.search = url.includes("?") ? url.slice(url.indexOf("?")) : "";
      },
    },
  };

  writeUrlState(
    "demo_retail",
    "sales_explorer.yaml",
    {
      q: "anc",
      filters: { dim_brand: ["Sony"] },
      hierFilter: { hier_category: "1/Electronics/Audio" },
      rangeFilters: {},
      rollup: true,
      sort: "num_revenue desc",
      page: 2,
    },
    false
  );
  assert.equal(calls.length, 1);
  assert.equal(calls[0].kind, "push");

  const parsed = readUrlState();
  assert.equal(parsed.project, "demo_retail");
  assert.equal(parsed.dashFile, "sales_explorer.yaml");
  assert.deepEqual(parsed.nav, {
    q: "anc",
    filters: { dim_brand: ["Sony"] },
    hierFilter: { hier_category: "1/Electronics/Audio" },
    rollup: true,
    sort: "num_revenue desc",
    page: 2,
  });

  // Malformed ?s= parameter degrades gracefully to null nav
  globalThis.window.location.search = "?p=demo_retail&s=%7Bbroken";
  assert.equal(readUrlState().nav, null);
});
