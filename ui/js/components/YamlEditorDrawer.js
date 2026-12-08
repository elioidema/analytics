import { html, useState, useEffect, useRef } from "../../vendor/htm-preact.mjs";
import { parseYamlText, dumpYaml } from "../discovery.js";

function triggerDownload(filename, content) {
  const blob = new Blob([content], { type: "text/yaml;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}

/**
 * Interactive YAML Editor Drawer supporting:
 *   1. Component block editing (KPI strip, individual Facet, Chart, 2D Pivot, or Records Table)
 *   2. Full dashboard definition editing (with live apply, reset, download, and Save to Disk)
 *   3. Dataset ingestion & mapping editing (projects/<name>/flow/flow.yaml)
 */
export function YamlEditorDrawer({
  target,          // { mode: "component" | "dashboard" | "flow", title, section?, index? }
  project,
  dashFile,
  dashboard,
  isDirty,
  flowYamlText,
  flowError,
  onClose,
  onSwitchTarget,
  onApplyDashboard,
  onResetDashboard,
  onUpdateFlowYaml,
}) {
  const [text, setText] = useState("");
  const [parseError, setParseError] = useState(null);
  const [statusMsg, setStatusMsg] = useState("");
  const fileHandles = useRef({});

  // Sync textarea whenever target or source data changes
  useEffect(() => {
    setParseError(null);
    if (!target) return;

    if (target.mode === "flow") {
      setText(flowYamlText ?? "");
    } else if (target.mode === "dashboard") {
      setText(dashboard ? dumpYaml(dashboard) : "");
    } else if (target.mode === "component" && dashboard) {
      const snippet = extractComponent(dashboard, target.section, target.index);
      setText(snippet !== undefined ? dumpYaml(snippet) : "");
    }
  }, [target, dashboard, flowYamlText]);

  // Clear status banner only when switching drawer target/tab
  useEffect(() => {
    setStatusMsg("");
  }, [target]);

  if (!target) return null;

  const extractComponent = (dash, section, index) => {
    if (section === "kpis") return dash.kpis || [];
    if (section === "records_table") return dash.records_table || {};
    if (section === "facets") return (dash.facets || [])[index];
    if (section === "charts") return (dash.charts || [])[index];
    if (section === "pivots") return (dash.pivots || [])[index];
    return dash;
  };

  const handleTextChange = (next) => {
    setText(next);
    setStatusMsg("");
    try {
      parseYamlText(next);
      setParseError(null);
    } catch (e) {
      setParseError(e.message);
    }
  };

  const handleKeyDown = (e) => {
    if (e.key === "Tab") {
      e.preventDefault();
      const el = e.target;
      const start = el.selectionStart;
      const end = el.selectionEnd;
      const next = text.slice(0, start) + "  " + text.slice(end);
      handleTextChange(next);
      requestAnimationFrame(() => {
        el.selectionStart = el.selectionEnd = start + 2;
      });
    } else if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
      e.preventDefault();
      handleApply();
    }
  };

  const buildFullDashboardFromEditor = () => {
    const parsed = parseYamlText(text);
    if (target.mode === "dashboard") {
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("Dashboard YAML must be a mapping/object.");
      }
      return parsed;
    }
    if (target.mode === "component") {
      const nextDash = JSON.parse(JSON.stringify(dashboard));
      if (target.section === "kpis") {
        if (!Array.isArray(parsed)) throw new Error("KPIs block must be a YAML list.");
        nextDash.kpis = parsed;
      } else if (target.section === "records_table") {
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error("records_table must be a YAML object.");
        }
        nextDash.records_table = parsed;
      } else if (target.section === "facets" || target.section === "charts" || target.section === "pivots") {
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error(`Component YAML must be a single object.`);
        }
        const arr = [...(nextDash[target.section] || [])];
        arr[target.index] = parsed;
        nextDash[target.section] = arr;
      }
      return nextDash;
    }
    return dashboard;
  };

  const handleApply = () => {
    try {
      if (target.mode === "flow") {
        const parsed = parseYamlText(text);
        if (!parsed || typeof parsed !== "object") {
          throw new Error("flow.yaml must be a valid YAML object.");
        }
        onUpdateFlowYaml(text);
        setParseError(null);
        setStatusMsg("Validated flow.yaml. Save or download it, then run flow.cmd run to ingest.");
        return;
      }
      const nextDash = buildFullDashboardFromEditor();
      setParseError(null);
      onApplyDashboard(nextDash);
      setStatusMsg("Applied live to dashboard!");
    } catch (e) {
      setParseError(e.message);
    }
  };

  const handleRemoveComponent = () => {
    if (target.mode !== "component") return;
    if (!["facets", "charts", "pivots"].includes(target.section)) return;
    const nextDash = JSON.parse(JSON.stringify(dashboard));
    const arr = [...(nextDash[target.section] || [])];
    arr.splice(target.index, 1);
    nextDash[target.section] = arr;
    onApplyDashboard(nextDash);
    onClose();
  };

  const getSavePayload = () => {
    if (target.mode === "flow") {
      parseYamlText(text); // ensure valid YAML before saving
      return { filename: "flow.yaml", content: text, handleKey: `${project}::flow.yaml` };
    }
    const nextDash = buildFullDashboardFromEditor();
    const outName = dashFile && dashFile.toLowerCase().endsWith(".json")
      ? dashFile.replace(/\.json$/i, ".yaml")
      : (dashFile || "dashboard.yaml");
    return { filename: outName, content: dumpYaml(nextDash), handleKey: `${project}::${outName}` };
  };

  const handleDownload = () => {
    try {
      const { filename, content } = getSavePayload();
      triggerDownload(filename, content);
      setStatusMsg(`Downloaded ${filename}`);
    } catch (e) {
      setParseError(e.message);
    }
  };

  const handleSaveToFile = async () => {
    try {
      const { filename, content, handleKey } = getSavePayload();
      // Apply live first if editing dashboard so UI & saved file always stay in sync
      if (target.mode !== "flow") {
        onApplyDashboard(buildFullDashboardFromEditor());
      } else {
        onUpdateFlowYaml(content);
      }

      if (typeof window.showSaveFilePicker === "function") {
        let handle = fileHandles.current[handleKey];
        if (!handle) {
          handle = await window.showSaveFilePicker({
            suggestedName: filename,
            types: [{ description: "YAML File", accept: { "text/yaml": [".yaml", ".yml"] } }],
          });
          fileHandles.current[handleKey] = handle;
        }
        const writable = await handle.createWritable();
        await writable.write(content);
        await writable.close();
        setStatusMsg(`Saved directly to ${handle.name}`);
      } else {
        // Fallback for browsers without File System Access API
        triggerDownload(filename, content);
        setStatusMsg(`Downloaded ${filename} (direct file save requires Chrome/Edge)`);
      }
    } catch (e) {
      if (e.name !== "AbortError") {
        setParseError(e.message);
      }
    }
  };

  const copyFlowCmd = () => {
    const cmd = `.\\engine\\bin\\flow.cmd run ${project}`;
    navigator.clipboard?.writeText(cmd);
    setStatusMsg(`Copied: ${cmd}`);
  };

  const canDelete = target.mode === "component" && ["facets", "charts", "pivots"].includes(target.section);
  const canDirectSave = typeof window.showSaveFilePicker === "function";

  return html`
    <div class="drawer-backdrop" onClick=${onClose}>
      <aside class="drawer-panel" onClick=${(e) => e.stopPropagation()}>
        <div class="drawer-header">
          <div>
            <div class="drawer-title">
              ${target.title || "YAML Editor"}
              ${target.mode !== "flow" && isDirty && html`<span class="dirty-badge">Unsaved</span>`}
            </div>
            <div class="drawer-subtitle">
              ${target.mode === "flow"
                ? `projects/${project}/flow/flow.yaml`
                : `projects/${project}/dashboards/${dashFile}`}
            </div>
          </div>
          <button class="btn" onClick=${onClose}>Close</button>
        </div>

        <!-- Mode Switcher Tabs -->
        <div class="drawer-tabs">
          ${target.mode === "component" && html`
            <button class="drawer-tab active">Component Block</button>
          `}
          <button
            class="drawer-tab ${target.mode === "dashboard" ? "active" : ""}"
            onClick=${() => onSwitchTarget({ mode: "dashboard", title: `Full Dashboard (${dashFile})` })}
          >
            Full Dashboard YAML
          </button>
          <button
            class="drawer-tab ${target.mode === "flow" ? "active" : ""}"
            onClick=${() => onSwitchTarget({ mode: "flow", title: `Dataset Mapping (flow.yaml)` })}
          >
            Dataset Mapping (flow.yaml)
          </button>
        </div>

        <!-- Body -->
        <div class="drawer-body">
          ${target.mode === "flow" && flowError && html`
            <div class="error-banner" style="margin-bottom:8px;">${flowError}</div>
          `}
          <textarea
            class="yaml-textarea"
            spellCheck="false"
            value=${text}
            onInput=${(e) => handleTextChange(e.target.value)}
            onKeyDown=${handleKeyDown}
          ></textarea>

          ${parseError && html`
            <div class="yaml-error">${parseError}</div>
          `}
          ${statusMsg && !parseError && html`
            <div class="yaml-status">${statusMsg}</div>
          `}
        </div>

        <!-- Footer Actions -->
        <div class="drawer-footer">
          <div class="drawer-actions-left">
            <button class="btn btn-primary" disabled=${Boolean(parseError)} onClick=${handleApply} title="Ctrl+Enter">
              ${target.mode === "flow" ? "Validate YAML" : "Apply Live"}
            </button>
            ${target.mode !== "flow" && isDirty && html`
              <button class="btn" onClick=${onResetDashboard}>Reset</button>
            `}
            ${canDelete && html`
              <button class="btn btn-danger" onClick=${handleRemoveComponent}>Remove</button>
            `}
          </div>

          <div class="drawer-actions-right">
            <button class="btn" disabled=${Boolean(parseError)} onClick=${handleDownload}>
              Download YAML
            </button>
            ${canDirectSave && html`
              <button class="btn btn-save" disabled=${Boolean(parseError)} onClick=${handleSaveToFile}>
                Save to File
              </button>
            `}
          </div>
        </div>

        ${target.mode === "flow" && html`
          <div class="drawer-hint">
            <span>After saving <code>flow.yaml</code>, re-ingest via:</span>
            <code class="hint-cmd" onClick=${copyFlowCmd} title="Click to copy">engine\\bin\\flow.cmd run ${project}</code>
          </div>
        `}
      </aside>
    </div>
  `;
}
