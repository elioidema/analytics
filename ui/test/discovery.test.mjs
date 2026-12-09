import test from "node:test";
import assert from "node:assert/strict";
import {
  parseYamlText,
  dumpYaml,
  listProjects,
  listDashboards,
  loadDashboard,
  loadEngineConfig,
  listFlowFiles,
  loadFlowYaml,
  listSchemaFields,
  discoverFactFieldMap,
} from "../js/discovery.js";

function makeResponse({ ok = true, status = ok ? 200 : 404, body = "" } = {}) {
  return {
    ok,
    status,
    async text() {
      return typeof body === "string" ? body : JSON.stringify(body);
    },
    async json() {
      return typeof body === "string" ? JSON.parse(body) : body;
    },
  };
}

class StubDOMParser {
  parseFromString(html) {
    const hrefs = [...String(html).matchAll(/<a\s+[^>]*href="([^"]*)"/gi)].map((m) => m[1]);
    return {
      querySelectorAll() {
        return hrefs.map((href) => ({ getAttribute: (attr) => (attr === "href" ? href : null) }));
      },
    };
  }
}

async function withMocks(fetchImpl, fn) {
  const prevFetch = globalThis.fetch;
  const prevDOMParser = globalThis.DOMParser;
  globalThis.fetch = fetchImpl;
  globalThis.DOMParser = StubDOMParser;
  try {
    return await fn();
  } finally {
    globalThis.fetch = prevFetch;
    if (prevDOMParser === undefined) delete globalThis.DOMParser;
    else globalThis.DOMParser = prevDOMParser;
  }
}

test("parseYamlText and dumpYaml round-trip structured YAML cleanly", () => {
  const obj = { id: "sales", currency: "EUR", kpis: [{ id: "rev", expr: "sum(num_revenue)" }] };
  const dumped = dumpYaml(obj);
  assert.match(dumped, /currency: EUR/);
  assert.deepEqual(parseYamlText(dumped), obj);
});

test("listProjects sorts Solr cores, defaults missing stats, and throws on HTTP error", async () => {
  await withMocks(
    async (url) => {
      assert.equal(url, "/solr/admin/cores?action=STATUS&wt=json");
      return makeResponse({
        body: {
          status: {
            demo_website: { index: { numDocs: 50000, sizeInBytes: 123456 } },
            demo_finance: { index: { numDocs: 36768 } },
            empty_core: {},
          },
        },
      });
    },
    async () => {
      const projects = await listProjects();
      assert.deepEqual(projects, [
        { name: "demo_finance", numDocs: 36768, sizeInBytes: 0 },
        { name: "demo_website", numDocs: 50000, sizeInBytes: 123456 },
        { name: "empty_core", numDocs: 0, sizeInBytes: 0 },
      ]);
    }
  );

  await withMocks(
    async () => makeResponse({ ok: false, status: 503 }),
    async () => {
      await assert.rejects(() => listProjects(), /Solr core discovery failed \(503\)/);
    }
  );
});

test("listDashboards parses Jetty directory HTML, falls back to index.json, and throws if unavailable", async () => {
  const html = `
    <html><body>
      <a href="../">Parent</a>
      <a href="/projects/demo/dashboards/z_view.yml">z_view.yml</a>
      <a href="actuals_vs_budget.yaml">actuals_vs_budget.yaml</a>
      <a href="legacy.json">legacy.json</a>
      <a href="index.json">index.json</a>
      <a href="notes.txt">notes.txt</a>
    </body></html>
  `;
  await withMocks(
    async () => makeResponse({ body: html }),
    async () => {
      const list = await listDashboards("demo");
      assert.deepEqual(list, ["actuals_vs_budget.yaml", "legacy.json", "z_view.yml"]);
    }
  );

  await withMocks(
    async (url) => {
      if (url.endsWith("/dashboards/")) return makeResponse({ ok: false, status: 403 });
      if (url.endsWith("/dashboards/index.json")) return makeResponse({ body: ["main.yaml", "ops.json"] });
      return makeResponse({ ok: false, status: 404 });
    },
    async () => {
      const list = await listDashboards("demo");
      assert.deepEqual(list, ["main.yaml", "ops.json"]);
    }
  );

  await withMocks(
    async () => makeResponse({ ok: false, status: 404 }),
    async () => {
      await assert.rejects(() => listDashboards("missing"), /Could not list dashboards for 'missing'/);
    }
  );
});

test("loadDashboard loads both YAML and JSON dashboards and reports HTTP errors", async () => {
  await withMocks(
    async (url) => {
      if (url.endsWith("main.yaml")) return makeResponse({ body: "id: main\ntitle: Main\n" });
      if (url.endsWith("alt.json")) return makeResponse({ body: '{"id":"alt","title":"Alt"}' });
      return makeResponse({ ok: false, status: 404 });
    },
    async () => {
      assert.deepEqual(await loadDashboard("p1", "main.yaml"), { id: "main", title: "Main" });
      assert.deepEqual(await loadDashboard("p1", "alt.json"), { id: "alt", title: "Alt" });
      await assert.rejects(() => loadDashboard("p1", "missing.yaml"), /HTTP 404/);
    }
  );
});

test("loadEngineConfig parses config.yaml and degrades safely to empty object on failure", async () => {
  await withMocks(
    async () => makeResponse({ body: "port: 8080\ncurrency: EUR\nlanguage: nl\n" }),
    async () => {
      const cfg = await loadEngineConfig();
      assert.equal(cfg.currency, "EUR");
      assert.equal(cfg.language, "nl");
    }
  );

  await withMocks(
    async () => makeResponse({ ok: false, status: 404 }),
    async () => {
      assert.deepEqual(await loadEngineConfig(), {});
    }
  );

  await withMocks(
    async () => makeResponse({ body: "" }),
    async () => {
      assert.deepEqual(await loadEngineConfig(), {});
    }
  );

  await withMocks(
    async () => {
      throw new Error("offline");
    },
    async () => {
      assert.deepEqual(await loadEngineConfig(), {});
    }
  );
});

test("listFlowFiles and loadFlowYaml discover multi-fact YAML files and fall back safely", async () => {
  const html = `
    <a href="sources/">sources/</a>
    <a href="budget.yaml">budget.yaml</a>
    <a href="actuals.yaml">actuals.yaml</a>
    <a href="hierarchies.yml">hierarchies.yml</a>
    <a href="README.md">README.md</a>
  `;
  await withMocks(
    async (url) => {
      if (url.endsWith("/flow/")) return makeResponse({ body: html });
      if (url.endsWith("/flow/budget.yaml")) return makeResponse({ body: "fact: budget\nmode: replace_fact\n" });
      return makeResponse({ ok: false, status: 404 });
    },
    async () => {
      assert.deepEqual(await listFlowFiles("demo_finance"), ["actuals.yaml", "budget.yaml", "hierarchies.yml"]);
      assert.match(await loadFlowYaml("demo_finance", "budget.yaml"), /fact: budget/);
      await assert.rejects(() => loadFlowYaml("demo_finance", "nope.yaml"), /Could not load flow\/nope\.yaml/);
    }
  );

  await withMocks(
    async () => {
      throw new Error("network error");
    },
    async () => {
      assert.deepEqual(await listFlowFiles("demo_retail"), ["flow.yaml"]);
    }
  );
});

test("listSchemaFields classifies Solr dynamic field prefixes and skips internal fields", async () => {
  await withMocks(
    async () =>
      makeResponse({
        body: {
          fields: {
            _version_: { type: "plong" },
            _text_: { type: "text_general" },
            id: { type: "string" },
            rollup_id: { type: "string" },
            dim_vendor: { type: "strings" },
            hier_org: { type: "strings" },
            num_actual: { type: "pdouble" },
            int_qty: { type: "plong" },
            dt_day: { type: "pdate" },
            txt_desc: { type: "text_general" },
            bool_bot: { type: "boolean" },
          },
        },
      }),
    async () => {
      const fields = await listSchemaFields("demo_finance");
      const byName = Object.fromEntries(fields.map((f) => [f.name, f.group]));
      assert.equal(byName._version_, undefined);
      assert.equal(byName._text_, undefined);
      assert.equal(byName.id, "key");
      assert.equal(byName.rollup_id, "key");
      assert.equal(byName.dim_vendor, "dim");
      assert.equal(byName.hier_org, "hier");
      assert.equal(byName.num_actual, "num");
      assert.equal(byName.int_qty, "num");
      assert.equal(byName.dt_day, "date");
      assert.equal(byName.txt_desc, "text");
      assert.equal(byName.bool_bot, "other");
    }
  );

  await withMocks(
    async () => makeResponse({ ok: false, status: 500 }),
    async () => {
      assert.deepEqual(await listSchemaFields("broken"), []);
    }
  );
});

test("discoverFactFieldMap auto-discovers fact field ownership and hierarchy max depths", async () => {
  let fetchCalled = false;
  await withMocks(
    async () => {
      fetchCalled = true;
      return makeResponse({ body: {} });
    },
    async () => {
      const res = await discoverFactFieldMap("demo_retail", [{ name: "dim_brand" }, { name: "num_revenue" }]);
      assert.equal(res, null);
      assert.equal(fetchCalled, false, "Should skip Solr query when dim_fact_type is absent");
    }
  );

  const schemaFields = [
    { name: "id" },
    { name: "dim_fact_type" },
    { name: "dim_department" },
    { name: "dim_vendor" },
    { name: "num_actual" },
    { name: "num_budget" },
    { name: "hier_org" },
  ];

  let capturedBody = null;
  await withMocks(
    async (url, opts) => {
      assert.equal(url, "/solr/demo_finance/query");
      assert.equal(opts.method, "POST");
      capturedBody = JSON.parse(opts.body);
      return makeResponse({
        body: {
          facets: {
            facts: {
              buckets: [
                {
                  val: "actuals",
                  count: 36000,
                  has__dim_department: { count: 36000 },
                  has__dim_vendor: { count: 36000 },
                  has__num_actual: { count: 36000 },
                  has__num_budget: { count: 0 },
                  has__hier_org: { count: 36000 },
                  hd__hier_org__0: { count: 36000 },
                  hd__hier_org__1: { count: 36000 },
                  hd__hier_org__2: { count: 36000 },
                  hd__hier_org__3: { count: 0 },
                },
                {
                  val: "budget",
                  count: 768,
                  has__dim_department: { count: 768 },
                  has__dim_vendor: { count: 0 },
                  has__num_actual: { count: 0 },
                  has__num_budget: { count: 768 },
                  has__hier_org: { count: 768 },
                  hd__hier_org__0: { count: 768 },
                  hd__hier_org__1: { count: 768 },
                  hd__hier_org__2: { count: 0 },
                },
              ],
            },
          },
        },
      });
    },
    async () => {
      const map = await discoverFactFieldMap("demo_finance", schemaFields);
      assert.ok(capturedBody.facet.facts.facet.has__dim_vendor);
      assert.ok(capturedBody.facet.facts.facet.hd__hier_org__2);
      assert.deepEqual(map.allFacts, ["actuals", "budget"]);
      assert.deepEqual(map.fieldOwners.dim_department, ["actuals", "budget"]);
      assert.deepEqual(map.fieldOwners.dim_vendor, ["actuals"]);
      assert.deepEqual(map.fieldOwners.num_budget, ["budget"]);
      assert.deepEqual(map.hierMaxDepth.hier_org, { actuals: 2, budget: 1 });
    }
  );

  // Single-fact response, HTTP failure, and network error all return null safely
  await withMocks(
    async () => makeResponse({ body: { facets: { facts: { buckets: [{ val: "only_one", count: 10 }] } } } }),
    async () => assert.equal(await discoverFactFieldMap("single", schemaFields), null)
  );
  await withMocks(
    async () => makeResponse({ ok: false, status: 500 }),
    async () => assert.equal(await discoverFactFieldMap("err", schemaFields), null)
  );
  await withMocks(
    async () => {
      throw new Error("boom");
    },
    async () => assert.equal(await discoverFactFieldMap("err", schemaFields), null)
  );
});
