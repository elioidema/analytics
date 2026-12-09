import { html, useState, useEffect, useRef, useCallback } from "../../vendor/htm-preact.mjs";
import { parseYamlText, dumpYaml } from "../discovery.js";
import { TrashIcon } from "./Icons.js";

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

function extractComponent(dash, section, index) {
  if (section === "kpis") return dash.kpis || [];
  if (section === "presets") return dash.presets || [];
  if (section === "records_table") return dash.records_table || {};
  if (section === "facets") return (dash.facets || [])[index];
  if (section === "charts") return (dash.charts || [])[index];
  if (section === "pivots") return (dash.pivots || [])[index];
  return dash;
}

function buildTemplate(section, schemaFields) {
  const firstDim = schemaFields.find((f) => f.group === "dim")?.name || "dim_brand";
  const secondDim = schemaFields.find((f) => f.group === "dim" && f.name !== firstDim)?.name || "dim_region";
  const firstNum = schemaFields.find((f) => f.group === "num")?.name || "num_revenue";
  const firstDate = schemaFields.find((f) => f.group === "date")?.name || "dt_order_date";
  const idSuffix = Math.floor(Math.random() * 900 + 100);

  if (section === "facets") {
    return {
      field: firstDim,
      label: firstDim.replace(/^dim_/, "").replace(/_/g, " "),
      limit: 12,
      searchable: true,
      metric: `sum(${firstNum})`,
      sort_by: "metric_desc",
    };
  }
  if (section === "charts") {
    return {
      id: `chart_${idSuffix}`,
      title: "New Stacked Trend",
      type: "stacked_bar",
      facet: { field: firstDate, type: "date_range", start: "2025-01-01T00:00:00Z", end: "2027-01-01T00:00:00Z", gap: "+1MONTH" },
      stack_by: { field: secondDim, limit: 5 },
      metrics: [{ id: "total", expr: `sum(${firstNum})`, label: "Total", format: "currency" }],
    };
  }
  if (section === "pivots") {
    return {
      id: `pivot_${idSuffix}`,
      title: "New Cross-Tab Matrix",
      rows: { field: firstDim, label: "Rows", limit: 8 },
      cols: { field: secondDim, label: "Columns", limit: 6 },
      metrics: [
        { id: "total", expr: `sum(${firstNum})`, label: "Total", format: "currency" },
        { id: "count", expr: "count()", label: "Count", format: "integer" },
      ],
    };
  }
  return {
    id: `kpi_${idSuffix}`,
    label: "New KPI",
    expr: `sum(${firstNum})`,
    format: "currency",
  };
}

/**
 * Focused YAML Editor Drawer:
 *   - Opens strictly to the clicked target (component, full dashboard, flow.yaml, or + add block)
 *   - Auto-applies valid edits live on close (Close button, backdrop click, Escape, or Ctrl/Cmd+Enter)
 *   - Shows + Facet / + Chart / + Pivot and Download / Save to File only when appropriate
 */
export function YamlEditorDrawer({
  target,          // { mode: "component" | "add" | "dashboard" | "flow", title, section?, index? }
  project,
  dashFile,
  dashboard,
  isDirty,
  flowYamlText,
  flowError,
  schemaFields,
  t,
  onClose,
  onSwitchTarget,
  onApplyDashboard,
  onMarkSaved,
  onResetDashboard,
  onUpdateFlowYaml,
}) {
  const [text, setText] = useState("");
  const [parseError, setParseError] = useState(null);
  const [statusMsg, setStatusMsg] = useState("");
  const [showFields, setShowFields] = useState(false);
  const textareaRef = useRef(null);
  const initialTextRef = useRef("");
  const fileHandles = useRef({});
  const tr = t || ((k) => k);

  useEffect(() => {
    setParseError(null);
    setStatusMsg("");
    if (!target) return;

    let initial = "";
    if (target.mode === "flow") {
      initial = flowYamlText ?? "";
    } else if (target.mode === "dashboard") {
      initial = dashboard ? dumpYaml(dashboard) : "";
    } else if (target.mode === "add") {
      initial = dumpYaml(buildTemplate(target.section, schemaFields || []));
    } else if (target.mode === "component" && dashboard) {
      const snippet = extractComponent(dashboard, target.section, target.index);
      initial = snippet !== undefined ? dumpYaml(snippet) : "";
    }
    initialTextRef.current = initial;
    setText(initial);
  }, [target, dashboard, flowYamlText]);

  const buildFullDashboardFromEditor = useCallback((rawText) => {
    const parsed = parseYamlText(rawText);
    if (target.mode === "dashboard") {
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error(tr("drawer.errDashboardObject"));
      }
      return parsed;
    }
    const nextDash = JSON.parse(JSON.stringify(dashboard));
    if (target.mode === "add") {
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error(tr("drawer.errNewComponentObject"));
      }
      const arr = [...(nextDash[target.section] || []), parsed];
      nextDash[target.section] = arr;
      return nextDash;
    }
    if (target.mode === "component") {
      if (target.section === "kpis") {
        if (!Array.isArray(parsed)) throw new Error(tr("drawer.errKpisList"));
        nextDash.kpis = parsed;
      } else if (target.section === "presets") {
        if (!Array.isArray(parsed)) throw new Error(tr("drawer.errPresetsList"));
        nextDash.presets = parsed;
      } else if (target.section === "records_table") {
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error(tr("drawer.errRecordsTableObject"));
        }
        nextDash.records_table = parsed;
      } else if (target.section === "facets" || target.section === "charts" || target.section === "pivots") {
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error(tr("drawer.errComponentObject"));
        }
        const arr = [...(nextDash[target.section] || [])];
        arr[target.index] = parsed;
        nextDash[target.section] = arr;
      }
      return nextDash;
    }
    return dashboard;
  }, [target, dashboard, tr]);

  const handleCloseWithApply = useCallback(() => {
    if (!target) return;
    const isModified = text !== initialTextRef.current;

    if (!isModified && target.mode !== "add") {
      onClose();
      return;
    }

    try {
      if (target.mode === "flow") {
        const parsed = parseYamlText(text);
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          throw new Error(tr("drawer.errFlowObject"));
        }
        onUpdateFlowYaml(text);
        setParseError(null);
        onClose();
        return;
      }
      const nextDash = buildFullDashboardFromEditor(text);
      setParseError(null);
      onApplyDashboard(nextDash);
      onClose();
    } catch (e) {
      setParseError(e.message);
    }
  }, [target, text, buildFullDashboardFromEditor, onApplyDashboard, onUpdateFlowYaml, onClose, tr]);

  useEffect(() => {
    if (!target) return;
    const onKey = (e) => {
      if (e.key === "Escape") {
        e.preventDefault();
        handleCloseWithApply();
      }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [target, handleCloseWithApply]);

  if (!target) return null;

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

  const insertAtCursor = (snippet) => {
    const el = textareaRef.current;
    if (!el) return;
    const start = el.selectionStart ?? text.length;
    const end = el.selectionEnd ?? text.length;
    const next = text.slice(0, start) + snippet + text.slice(end);
    handleTextChange(next);
    requestAnimationFrame(() => {
      el.focus();
      el.selectionStart = el.selectionEnd = start + snippet.length;
    });
  };

  const handleKeyDown = (e) => {
    if (e.key === "Tab") {
      e.preventDefault();
      insertAtCursor("  ");
    } else if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
      e.preventDefault();
      handleCloseWithApply();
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
      parseYamlText(text);
      return { filename: "flow.yaml", content: text, handleKey: `${project}::flow.yaml` };
    }
    const nextDash = buildFullDashboardFromEditor(text);
    const outName = dashFile && dashFile.toLowerCase().endsWith(".json")
      ? dashFile.replace(/\.json$/i, ".yaml")
      : (dashFile || "dashboard.yaml");
    return { filename: outName, content: dumpYaml(nextDash), handleKey: `${project}::${outName}`, nextDash };
  };

  const handleDownload = () => {
    try {
      const { filename, content, nextDash } = getSavePayload();
      if (target.mode !== "flow" && nextDash) {
        onApplyDashboard(nextDash);
        initialTextRef.current = content;
      } else if (target.mode === "flow") {
        onUpdateFlowYaml(content);
        initialTextRef.current = content;
      }
      triggerDownload(filename, content);
      setStatusMsg(tr("drawer.downloaded", { file: filename }));
    } catch (e) {
      setParseError(e.message);
    }
  };

  const handleSaveToFile = async () => {
    try {
      const { filename, content, handleKey, nextDash } = getSavePayload();
      if (target.mode !== "flow" && nextDash) {
        onApplyDashboard(nextDash);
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
        initialTextRef.current = content;
        if (target.mode !== "flow" && nextDash && onMarkSaved) {
          onMarkSaved(nextDash);
        }
        setStatusMsg(tr("drawer.savedDirectly", { file: handle.name }));
      } else {
        initialTextRef.current = content;
        triggerDownload(filename, content);
        setStatusMsg(tr("drawer.downloaded", { file: filename }));
      }
    } catch (e) {
      if (e.name !== "AbortError") setParseError(e.message);
    }
  };

  const copyFlowCmd = () => {
    const cmd = `.\\engine\\bin\\flow.cmd run ${project}`;
    navigator.clipboard?.writeText(cmd);
    setStatusMsg(tr("drawer.copied", { cmd }));
  };

  const isFileMode = target.mode === "dashboard" || target.mode === "flow";
  const isModified = text !== initialTextRef.current;
  const canDelete = target.mode === "component" && ["facets", "charts", "pivots"].includes(target.section);
  const canDiscard = isModified || Boolean(parseError) || target.mode === "add";
  const canReset = target.mode === "dashboard" && isDirty;
  const canDirectSave = typeof window.showSaveFilePicker === "function";
  const showFooter = isFileMode || canDelete || canDiscard || canReset;

  return html`
    <div class="drawer-backdrop" onClick=${handleCloseWithApply}>
      <aside class="drawer-panel" onClick=${(e) => e.stopPropagation()}>
        <div class="drawer-header">
          <div>
            <div class="drawer-title">
              ${target.title || tr("drawer.defaultTitle")}
              ${target.mode !== "flow" && (isDirty || isModified) && html`<span class="dirty-badge">${tr("topbar.unsaved")}</span>`}
            </div>
            <div class="drawer-subtitle">
              ${target.mode === "flow"
                ? `projects/${project}/flow/flow.yaml`
                : `projects/${project}/dashboards/${dashFile}`}
            </div>
          </div>
          <button
            class="btn"
            onClick=${handleCloseWithApply}
            title=${isModified || target.mode === "add" ? tr("drawer.closeApplyTooltip") : tr("drawer.closeTooltip")}
          >
            ${tr("common.close")}
          </button>
        </div>

        ${target.mode === "dashboard" && html`
          <div class="drawer-add-strip">
            <span class="drawer-add-label">${tr("drawer.quickAdd")}</span>
            <button class="mini-add-btn" onClick=${() => onSwitchTarget({ mode: "add", section: "facets", title: tr("drawer.addFacetTitle") })}>${tr("drawer.addFacetBtn")}</button>
            <button class="mini-add-btn" onClick=${() => onSwitchTarget({ mode: "add", section: "charts", title: tr("drawer.addChartTitle") })}>${tr("drawer.addChartBtn")}</button>
            <button class="mini-add-btn" onClick=${() => onSwitchTarget({ mode: "add", section: "pivots", title: tr("drawer.addPivotTitle") })}>${tr("drawer.addPivotBtn")}</button>
          </div>
        `}

        <!-- Live Schema Field Picker (from Solr /admin/luke) -->
        ${schemaFields && schemaFields.length > 0 && html`
          <div class="field-picker">
            <div class="field-picker-hdr" onClick=${() => setShowFields((v) => !v)}>
              <span>${tr("drawer.indexedFields", { n: schemaFields.length })}</span>
              <span>${showFields ? "▾" : "▸"}</span>
            </div>
            ${showFields && html`
              <div class="field-chips">
                ${schemaFields.map((f) => html`
                  <button
                    key=${f.name}
                    class="field-chip field-chip-${f.group}"
                    onClick=${() => insertAtCursor(f.name)}
                    title=${tr("drawer.fieldChipTooltip", { name: f.name, type: f.type })}
                  >
                    ${f.name}
                  </button>
                `)}
              </div>
            `}
          </div>
        `}

        <!-- Body -->
        <div class="drawer-body">
          ${target.mode === "flow" && flowError && html`
            <div class="error-banner" style="margin-bottom:8px;">${flowError}</div>
          `}
          <textarea
            ref=${textareaRef}
            class="yaml-textarea"
            spellCheck="false"
            value=${text}
            onInput=${(e) => handleTextChange(e.target.value)}
            onKeyDown=${handleKeyDown}
          ></textarea>

          ${parseError && html`<div class="yaml-error">${parseError}</div>`}
          ${statusMsg && !parseError && html`<div class="yaml-status">${statusMsg}</div>`}
        </div>

        <!-- Footer Actions (only shown when relevant) -->
        ${showFooter && html`
          <div class="drawer-footer">
            <div class="drawer-actions-left">
              ${canDiscard && html`
                <button class="btn" onClick=${onClose} title=${tr("drawer.discardTooltip")}>
                  ${target.mode === "add" ? tr("common.cancel") : tr("common.discard")}
                </button>
              `}
              ${canReset && html`
                <button class="btn" onClick=${onResetDashboard} title=${tr("drawer.resetTooltip")}>
                  ${tr("common.reset")}
                </button>
              `}
              ${canDelete && html`
                <button
                  class="icon-danger-btn"
                  onClick=${handleRemoveComponent}
                  title=${tr("drawer.removeTooltip")}
                  aria-label=${tr("drawer.removeTooltip")}
                >
                  <${TrashIcon} size=${14} />
                </button>
              `}
            </div>

            ${isFileMode && html`
              <div class="drawer-actions-right">
                <button class="btn" disabled=${Boolean(parseError)} onClick=${handleDownload}>
                  ${tr("drawer.downloadYaml")}
                </button>
                ${canDirectSave && html`
                  <button class="btn btn-save" disabled=${Boolean(parseError)} onClick=${handleSaveToFile}>
                    ${tr("drawer.saveToFile")}
                  </button>
                `}
              </div>
            `}
          </div>
        `}

        ${target.mode === "flow" && html`
          <div class="drawer-hint">
            <span>${tr("drawer.flowHint")}</span>
            <code class="hint-cmd" onClick=${copyFlowCmd} title=${tr("drawer.clickToCopy")}>engine\\bin\\flow.cmd run ${project}</code>
          </div>
        `}
      </aside>
    </div>
  `;
}
