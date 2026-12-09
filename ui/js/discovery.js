import { load as parseYaml, dump as stringifyYaml } from "../vendor/js-yaml.mjs";

export function parseYamlText(text) {
  return parseYaml(text);
}

export function dumpYaml(obj) {
  return stringifyYaml(obj, { lineWidth: 120, noRefs: true, sortKeys: false });
}

export async function listProjects() {
  const resp = await fetch("/solr/admin/cores?action=STATUS&wt=json", { cache: "no-store" });
  if (!resp.ok) throw new Error(`Solr core discovery failed (${resp.status})`);
  const data = await resp.json();
  const status = data.status || {};
  return Object.keys(status)
    .sort()
    .map((name) => ({
      name,
      numDocs: status[name]?.index?.numDocs ?? 0,
      sizeInBytes: status[name]?.index?.sizeInBytes ?? 0,
    }));
}

export async function listDashboards(project) {
  // 1. Parse Jetty directory listing HTML for .yaml / .yml / .json files (zero 404 noise)
  const dirResp = await fetch(`/projects/${encodeURIComponent(project)}/dashboards/`, { cache: "no-store" });
  if (dirResp.ok) {
    const html = await dirResp.text();
    const doc = new DOMParser().parseFromString(html, "text/html");
    const files = new Set();
    for (const a of doc.querySelectorAll("a[href]")) {
      const rawHref = a.getAttribute("href") || "";
      const fileName = decodeURIComponent(rawHref.split("/").filter(Boolean).pop() || "");
      if (/\.(ya?ml|json)$/i.test(fileName) && fileName !== "index.json") {
        files.add(fileName);
      }
    }
    if (files.size > 0) return Array.from(files).sort();
  }

  // 2. Fallback to optional index.json manifest if directory listing is disabled
  const manifestResp = await fetch(`/projects/${encodeURIComponent(project)}/dashboards/index.json`, { cache: "no-store" });
  if (manifestResp.ok) {
    const list = await manifestResp.json();
    if (Array.isArray(list)) return list;
  }

  throw new Error(`Could not list dashboards for '${project}' (HTTP ${dirResp.status})`);
}

export async function loadDashboard(project, fileName) {
  const url = `/projects/${encodeURIComponent(project)}/dashboards/${encodeURIComponent(fileName)}`;
  const resp = await fetch(url, { cache: "no-store" });
  if (!resp.ok) throw new Error(`Failed to load dashboard ${fileName} (HTTP ${resp.status})`);
  const text = await resp.text();
  if (fileName.toLowerCase().endsWith(".json")) {
    return JSON.parse(text);
  }
  return parseYaml(text);
}

export async function loadEngineConfig() {
  try {
    const resp = await fetch("/config/config.yaml", { cache: "no-store" });
    if (!resp.ok) return {};
    const parsed = parseYaml(await resp.text());
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

export async function listFlowFiles(project) {
  try {
    const dirResp = await fetch(`/projects/${encodeURIComponent(project)}/flow/`, { cache: "no-store" });
    if (dirResp.ok) {
      const html = await dirResp.text();
      const doc = new DOMParser().parseFromString(html, "text/html");
      const files = new Set();
      for (const a of doc.querySelectorAll("a[href]")) {
        const rawHref = a.getAttribute("href") || "";
        const fileName = decodeURIComponent(rawHref.split("/").filter(Boolean).pop() || "");
        if (/\.ya?ml$/i.test(fileName)) files.add(fileName);
      }
      if (files.size > 0) return Array.from(files).sort();
    }
  } catch {
    // Fallback below
  }
  return ["flow.yaml"];
}

export async function loadFlowYaml(project, fileName = "flow.yaml") {
  const url = `/projects/${encodeURIComponent(project)}/flow/${encodeURIComponent(fileName)}`;
  const resp = await fetch(url, { cache: "no-store" });
  if (!resp.ok) {
    throw new Error(`Could not load flow/${fileName} for '${project}' (HTTP ${resp.status})`);
  }
  return await resp.text();
}

export async function listSchemaFields(project) {
  const resp = await fetch(`/solr/${encodeURIComponent(project)}/admin/luke?numTerms=0&wt=json`, { cache: "no-store" });
  if (!resp.ok) return [];
  const data = await resp.json();
  const fieldsObj = data.fields || {};
  return Object.entries(fieldsObj)
    .filter(([name]) => !name.startsWith("_"))
    .map(([name, info]) => {
      let group = "other";
      if (name.startsWith("dim_")) group = "dim";
      else if (name.startsWith("hier_")) group = "hier";
      else if (name.startsWith("num_") || name.startsWith("int_")) group = "num";
      else if (name.startsWith("dt_")) group = "date";
      else if (name.startsWith("txt_")) group = "text";
      else if (name === "rollup_id" || name === "id") group = "key";
      return { name, type: info?.type || "string", group };
    })
    .sort((a, b) => a.name.localeCompare(b.name));
}

/**
 * Auto-discovers per-fact field ownership and hierarchy max depths for multi-fact projects
 * (cores containing `dim_fact_type`). Returns `null` immediately for single-fact projects.
 */
export async function discoverFactFieldMap(project, schemaFields = []) {
  const hasFactType = (schemaFields || []).some((f) => f.name === "dim_fact_type");
  if (!hasFactType) return null;

  const candidateFields = (schemaFields || [])
    .map((f) => f.name)
    .filter((name) => name !== "dim_fact_type" && name !== "id" && !name.startsWith("_"));

  const subFacet = {};
  const hierFields = [];
  for (const field of candidateFields) {
    subFacet[`has__${field}`] = { type: "query", q: `${field}:[* TO *]` };
    if (field.startsWith("hier_")) {
      hierFields.push(field);
      for (let d = 0; d <= 5; d++) {
        subFacet[`hd__${field}__${d}`] = { type: "query", q: `${field}:${d}/*` };
      }
    }
  }

  try {
    const resp = await fetch(`/solr/${encodeURIComponent(project)}/query`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        query: "*:*",
        limit: 0,
        facet: {
          facts: {
            type: "terms",
            field: "dim_fact_type",
            limit: 50,
            mincount: 1,
            facet: subFacet,
          },
        },
      }),
    });
    if (!resp.ok) return null;
    const raw = await resp.json();
    const buckets = raw?.facets?.facts?.buckets || [];
    if (buckets.length <= 1) return null;

    const allFacts = buckets.map((b) => String(b.val));
    const fieldOwners = {};
    const hierMaxDepth = {};

    for (const field of candidateFields) {
      const owners = [];
      for (const b of buckets) {
        if ((b[`has__${field}`]?.count ?? 0) > 0) {
          owners.push(String(b.val));
        }
      }
      if (owners.length > 0) fieldOwners[field] = owners;
    }

    for (const hf of hierFields) {
      const depths = {};
      for (const b of buckets) {
        let maxD = -1;
        for (let d = 0; d <= 5; d++) {
          if ((b[`hd__${hf}__${d}`]?.count ?? 0) > 0) maxD = d;
        }
        if (maxD >= 0) depths[String(b.val)] = maxD;
      }
      if (Object.keys(depths).length > 0) hierMaxDepth[hf] = depths;
    }

    return { allFacts, fieldOwners, hierMaxDepth };
  } catch {
    return null;
  }
}
