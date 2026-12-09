import { html, useState, useEffect, useRef, useCallback, useMemo } from "../../vendor/htm-preact.mjs";
import { parseYamlText, dumpYaml } from "../discovery.js";
import {
  getYamlAutocompleteContext,
  applyYamlAutocomplete,
  findAddableSections,
  insertSectionItem,
} from "../yaml-assist.js";
import { TrashIcon, PlusIcon } from "./Icons.js";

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

/**
 * Focused YAML Editor Drawer:
 *   - Opens strictly to the clicked target (component, full dashboard, or flow.yaml)
 *   - Auto-applies valid edits live on close (Close button, backdrop click, Escape, or Ctrl/Cmd+Enter)
 *   - Shows fixed-option autocomplete dropdowns when editing enumerated YAML fields
 *   - Renders inline `+` icons at the end of list sections directly inside the code editor
 */
export function YamlEditorDrawer({
  target,          // { mode: "component" | "dashboard" | "flow", title, section?, index? }
  project,
  dashFile,
  dashboard,
  isDirty,
  flowYamlText,
  flowError,
  schemaFields,
  t,
  onClose,
  onApplyDashboard,
  onMarkSaved,
  onResetDashboard,
  onUpdateFlowYaml,
}) {
  const [text, setText] = useState("");
  const [parseError, setParseError] = useState(null);
  const [statusMsg, setStatusMsg] = useState("");
  const [showFields, setShowFields] = useState(false);
  const [ac, setAc] = useState(null);
  const [acIndex, setAcIndex] = useState(0);
  const [caretLine, setCaretLine] = useState(-1);
  const [scrollPos, setScrollPos] = useState({ top: 0, left: 0 });
  const [editorMetrics, setEditorMetrics] = useState({
    lineHeight: 20,
    charWidth: 7.5,
    paddingTop: 12,
    paddingLeft: 12,
    clientWidth: 560,
    clientHeight: 400,
  });

  const textareaRef = useRef(null);
  const measureRef = useRef(null);
  const acListRef = useRef(null);
  const acRef = useRef(null);
  const dismissedSigRef = useRef(null);
  const initialTextRef = useRef("");
  const fileHandles = useRef({});
  const tr = t || ((k) => k);

  acRef.current = ac;

  useEffect(() => {
    setParseError(null);
    setStatusMsg("");
    setAc(null);
    setAcIndex(0);
    setCaretLine(-1);
    setScrollPos({ top: 0, left: 0 });
    dismissedSigRef.current = null;
    if (!target) return;

    let initial = "";
    if (target.mode === "flow") {
      initial = flowYamlText ?? "";
    } else if (target.mode === "dashboard") {
      initial = dashboard ? dumpYaml(dashboard) : "";
    } else if (target.mode === "component" && dashboard) {
      const snippet = extractComponent(dashboard, target.section, target.index);
      initial = snippet !== undefined ? dumpYaml(snippet) : "";
    }
    initialTextRef.current = initial;
    setText(initial);
  }, [target, dashboard, flowYamlText]);

  const syncEditorMetrics = useCallback(() => {
    const el = textareaRef.current;
    if (!el) return;
    const cs = window.getComputedStyle(el);
    const lineHeight = parseFloat(cs.lineHeight) || 20;
    const paddingTop = parseFloat(cs.paddingTop) || 12;
    const paddingLeft = parseFloat(cs.paddingLeft) || 12;
    let charWidth = 7.5;
    if (measureRef.current) {
      const w = measureRef.current.getBoundingClientRect().width;
      if (w > 0) charWidth = w / 10;
    }
    setEditorMetrics({
      lineHeight,
      charWidth,
      paddingTop,
      paddingLeft,
      clientWidth: el.clientWidth || 560,
      clientHeight: el.clientHeight || 400,
    });
  }, []);

  useEffect(() => {
    if (!target) return;
    const rafId = requestAnimationFrame(syncEditorMetrics);
    const el = textareaRef.current;
    let ro = null;
    if (el && typeof ResizeObserver !== "undefined") {
      ro = new ResizeObserver(syncEditorMetrics);
      ro.observe(el);
    }
    window.addEventListener("resize", syncEditorMetrics);
    return () => {
      cancelAnimationFrame(rafId);
      if (ro) ro.disconnect();
      window.removeEventListener("resize", syncEditorMetrics);
    };
  }, [target, showFields, syncEditorMetrics]);

  // Keep active autocomplete option scrolled into view
  useEffect(() => {
    if (!ac || !acListRef.current) return;
    const activeEl = acListRef.current.querySelector(".yaml-ac-item.active");
    if (activeEl && typeof activeEl.scrollIntoView === "function") {
      activeEl.scrollIntoView({ block: "nearest" });
    }
  }, [ac, acIndex]);

  const buildFullDashboardFromEditor = useCallback((rawText) => {
    const parsed = parseYamlText(rawText);
    if (target.mode === "dashboard") {
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error(tr("drawer.errDashboardObject"));
      }
      return parsed;
    }
    const nextDash = JSON.parse(JSON.stringify(dashboard));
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

    if (!isModified) {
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
        if (acRef.current) {
          dismissedSigRef.current = `${acRef.current.lineIdx}:${acRef.current.key}`;
          setAc(null);
          return;
        }
        handleCloseWithApply();
      }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [target, handleCloseWithApply]);

  const addableSections = useMemo(() => findAddableSections(text, target), [text, target]);

  if (!target) return null;

  const updateAutocomplete = (docText, cursorPos, { force = false } = {}) => {
    if (typeof cursorPos !== "number") {
      setAc(null);
      return;
    }
    const lineIdx = docText.slice(0, cursorPos).split("\n").length - 1;
    setCaretLine(lineIdx);

    const ctx = getYamlAutocompleteContext(docText, cursorPos, target);
    if (!ctx) {
      dismissedSigRef.current = null;
      setAc(null);
      return;
    }
    const sig = `${ctx.lineIdx}:${ctx.key}`;
    if (!force && dismissedSigRef.current === sig) {
      setAc(null);
      return;
    }
    if (force || dismissedSigRef.current !== sig) {
      dismissedSigRef.current = null;
    }
    setAc(ctx);
    const exactIdx = ctx.exactMatch ? ctx.options.indexOf(ctx.exactMatch) : -1;
    setAcIndex(exactIdx >= 0 ? exactIdx : 0);
  };

  const handleTextChange = (next, cursorPos = null, opts = {}) => {
    setText(next);
    setStatusMsg("");
    try {
      parseYamlText(next);
      setParseError(null);
    } catch (e) {
      setParseError(e.message);
    }
    if (opts.suppressAutocomplete) {
      setAc(null);
    } else if (typeof cursorPos === "number") {
      updateAutocomplete(next, cursorPos, { force: true });
    }
  };

  const applyOption = (option) => {
    if (!ac) return;
    const el = textareaRef.current;
    const { nextText, nextCursorPos } = applyYamlAutocomplete(text, ac, option);
    dismissedSigRef.current = `${ac.lineIdx}:${ac.key}`;
    handleTextChange(nextText, nextCursorPos, { suppressAutocomplete: true });
    requestAnimationFrame(() => {
      if (!el) return;
      el.focus();
      el.selectionStart = el.selectionEnd = nextCursorPos;
    });
  };

  const insertAtCursor = (snippet) => {
    const el = textareaRef.current;
    if (!el) return;
    const start = el.selectionStart ?? text.length;
    const end = el.selectionEnd ?? text.length;
    const next = text.slice(0, start) + snippet + text.slice(end);
    const nextPos = start + snippet.length;
    handleTextChange(next, nextPos);
    requestAnimationFrame(() => {
      el.focus();
      el.selectionStart = el.selectionEnd = nextPos;
    });
  };

  const handleInlineAdd = (sec) => {
    const el = textareaRef.current;
    const { nextText, selectionStart, selectionEnd, insertedStartLine } = insertSectionItem(
      text,
      sec,
      schemaFields || []
    );
    dismissedSigRef.current = null;
    handleTextChange(nextText, selectionStart, { suppressAutocomplete: true });
    requestAnimationFrame(() => {
      if (!el) return;
      el.focus();
      el.selectionStart = selectionStart;
      el.selectionEnd = selectionEnd;
      const targetY = Math.max(0, editorMetrics.paddingTop + (insertedStartLine - 2) * editorMetrics.lineHeight);
      if (targetY < el.scrollTop || targetY > el.scrollTop + el.clientHeight - editorMetrics.lineHeight * 4) {
        el.scrollTop = targetY;
        setScrollPos({ top: el.scrollTop, left: el.scrollLeft });
      }
      setCaretLine(insertedStartLine);
    });
  };

  const handleKeyDown = (e) => {
    if (ac && ac.options.length > 0) {
      if (e.key === "ArrowDown") {
        e.preventDefault();
        setAcIndex((idx) => (idx + 1) % ac.options.length);
        return;
      }
      if (e.key === "ArrowUp") {
        e.preventDefault();
        setAcIndex((idx) => (idx - 1 + ac.options.length) % ac.options.length);
        return;
      }
      if (e.key === "Enter" || e.key === "Tab") {
        e.preventDefault();
        applyOption(ac.options[acIndex] ?? ac.options[0]);
        return;
      }
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        dismissedSigRef.current = `${ac.lineIdx}:${ac.key}`;
        setAc(null);
        return;
      }
    }

    if (e.key === "Tab") {
      e.preventDefault();
      insertAtCursor("  ");
    } else if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
      e.preventDefault();
      handleCloseWithApply();
    }
  };

  const handleKeyUp = (e) => {
    if (["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Home", "End"].includes(e.key)) {
      if (ac && (e.key === "ArrowUp" || e.key === "ArrowDown")) return;
      updateAutocomplete(e.target.value, e.target.selectionStart);
    }
  };

  const handleCursorClick = (e) => {
    updateAutocomplete(e.target.value, e.target.selectionStart, { force: true });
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
  const canDiscard = isModified || Boolean(parseError);
  const canReset = target.mode === "dashboard" && isDirty;
  const canDirectSave = typeof window.showSaveFilePicker === "function";
  const showFooter = isFileMode || canDelete || canDiscard || canReset;

  // Compute floating position for the autocomplete dropdown
  let acStyle = null;
  if (ac) {
    const lineStart = text.lastIndexOf("\n", Math.max(0, ac.anchorPos - 1)) + 1;
    const anchorCol = Math.max(0, ac.anchorPos - lineStart);
    const estHeight = Math.min(220, 30 + ac.options.length * 28);
    const belowTop = editorMetrics.paddingTop + (ac.lineIdx + 1) * editorMetrics.lineHeight - scrollPos.top + 3;
    const aboveTop = editorMetrics.paddingTop + ac.lineIdx * editorMetrics.lineHeight - scrollPos.top - estHeight - 3;
    const top =
      belowTop + estHeight > editorMetrics.clientHeight && aboveTop > 4
        ? aboveTop
        : Math.max(4, Math.min(belowTop, editorMetrics.clientHeight - 60));
    const rawLeft = editorMetrics.paddingLeft + anchorCol * editorMetrics.charWidth - scrollPos.left;
    const left = Math.max(8, Math.min(rawLeft, Math.max(8, editorMetrics.clientWidth - 210)));
    acStyle = `top:${Math.round(top)}px;left:${Math.round(left)}px;`;
  }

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
            title=${isModified ? tr("drawer.closeApplyTooltip") : tr("drawer.closeTooltip")}
          >
            ${tr("common.close")}
          </button>
        </div>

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

          <div class="yaml-editor-wrap">
            <span ref=${measureRef} class="yaml-measure-char" aria-hidden="true">0000000000</span>
            <textarea
              ref=${textareaRef}
              class="yaml-textarea"
              wrap="off"
              spellCheck="false"
              value=${text}
              onInput=${(e) => handleTextChange(e.target.value, e.target.selectionStart)}
              onKeyDown=${handleKeyDown}
              onKeyUp=${handleKeyUp}
              onClick=${handleCursorClick}
              onScroll=${(e) => setScrollPos({ top: e.target.scrollTop, left: e.target.scrollLeft })}
              onBlur=${() => {
                setAc(null);
                setCaretLine(-1);
              }}
            ></textarea>

            <!-- Inline '+' buttons at the end of list sections -->
            ${addableSections.length > 0 && html`
              <div class="yaml-section-overlay" aria-hidden="false">
                ${addableSections.map((sec) => {
                  const top =
                    editorMetrics.paddingTop +
                    sec.endLine * editorMetrics.lineHeight -
                    scrollPos.top +
                    (editorMetrics.lineHeight - 18) / 2;
                  if (top < -20 || top > editorMetrics.clientHeight + 4) return null;

                  const rawLeft =
                    editorMetrics.paddingLeft +
                    sec.lineText.length * editorMetrics.charWidth -
                    scrollPos.left +
                    10;
                  const maxLeft = Math.max(editorMetrics.paddingLeft, editorMetrics.clientWidth - 30);
                  if (caretLine === sec.endLine && rawLeft > maxLeft - 14) return null;
                  const left = Math.max(editorMetrics.paddingLeft, Math.min(rawLeft, maxLeft));
                  const label = tr(`drawer.inlineAdd.${sec.section}`);

                  return html`
                    <button
                      key=${`${sec.section}-${sec.headerLine}`}
                      type="button"
                      class="yaml-inline-add-btn"
                      style=${`top:${Math.round(top)}px;left:${Math.round(left)}px;`}
                      onMouseDown=${(e) => e.preventDefault()}
                      onClick=${() => handleInlineAdd(sec)}
                      title=${label}
                      aria-label=${label}
                    >
                      <${PlusIcon} size=${11} />
                    </button>
                  `;
                })}
              </div>
            `}

            <!-- Fixed-Option YAML Autocomplete Dropdown -->
            ${ac && acStyle && html`
              <div
                class="yaml-ac-menu"
                style=${acStyle}
                role="listbox"
                aria-label=${ac.key}
                onMouseDown=${(e) => e.preventDefault()}
              >
                <div class="yaml-ac-header">
                  <span class="yaml-ac-key">${ac.key}</span>
                  <span class="yaml-ac-hint">${tr("drawer.autocompleteHint")}</span>
                </div>
                <div class="yaml-ac-list" ref=${acListRef}>
                  ${ac.options.map((opt, idx) => {
                    const isActive = idx === acIndex;
                    const isCurrent = ac.exactMatch === opt;
                    return html`
                      <button
                        key=${opt}
                        type="button"
                        role="option"
                        aria-selected=${isActive}
                        class="yaml-ac-item ${isActive ? "active" : ""} ${isCurrent ? "current" : ""}"
                        onMouseEnter=${() => setAcIndex(idx)}
                        onMouseDown=${(e) => {
                          e.preventDefault();
                          applyOption(opt);
                        }}
                      >
                        <span class="yaml-ac-opt">${opt}</span>
                        ${isCurrent && html`<span class="yaml-ac-check" aria-hidden="true">✓</span>`}
                      </button>
                    `;
                  })}
                </div>
              </div>
            `}
          </div>

          ${parseError && html`<div class="yaml-error">${parseError}</div>`}
          ${statusMsg && !parseError && html`<div class="yaml-status">${statusMsg}</div>`}
        </div>

        <!-- Footer Actions (only shown when relevant) -->
        ${showFooter && html`
          <div class="drawer-footer">
            <div class="drawer-actions-left">
              ${canDiscard && html`
                <button class="btn" onClick=${onClose} title=${tr("drawer.discardTooltip")}>
                  ${tr("common.discard")}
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
