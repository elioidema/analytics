import { html, useState } from "../../vendor/htm-preact.mjs";
import { formatValue } from "../metrics.js";
import { PencilIcon } from "./Icons.js";

export function PivotCard({ pivot, formatOpts, t, onCellClick, onSingleRefine, onEditYaml }) {
  const tr = t || ((k) => k);
  const { def, cols, rows } = pivot;
  const metrics = def.metrics || [{ id: "count", label: "Count", expr: "count()", format: "integer" }];
  const [activeMetricId, setActiveMetricId] = useState(metrics[0]?.id || "count");
  const activeMetric = metrics.find((m) => m.id === activeMetricId) || metrics[0];

  // Compute max cell value for heatmap shading
  let maxVal = 0;
  for (const r of rows) {
    for (const c of cols) {
      const v = Number(r.cells[c]?.metrics?.[activeMetric.id] ?? 0);
      if (v > maxVal) maxVal = v;
    }
  }

  return html`
    <section class="card">
      <div class="card-header">
        <span>${def.title}</span>
        <div style="display:flex; align-items:center; gap:8px;">
          ${metrics.length > 1 && html`
            <div class="pill-group">
              ${metrics.map((m) => html`
                <button
                  class="pill-btn ${m.id === activeMetric.id ? "active" : ""}"
                  onClick=${() => setActiveMetricId(m.id)}
                >
                  ${m.label || m.id}
                </button>
              `)}
            </div>
          `}
          ${onEditYaml && html`
            <button class="yaml-edit-btn" onClick=${onEditYaml} title=${tr("pivot.editTooltip")} aria-label=${tr("pivot.editTooltip")}>
              <${PencilIcon} />
            </button>
          `}
        </div>
      </div>
      <div class="table-wrap">
        <table class="pivot-table">
          <thead>
            <tr>
              <th>${def.rows.label || def.rows.field}</th>
              ${cols.map((c) => html`
                <th class="td-num pivot-hdr-click" onClick=${() => onSingleRefine(def.cols.field, c)} title=${tr("pivot.filterBy", { val: c })}>
                  ${c}
                </th>
              `)}
              <th class="td-num pivot-total-hdr">${tr("pivot.total")}</th>
            </tr>
          </thead>
          <tbody>
            ${rows.length === 0 && html`
              <tr><td colspan=${cols.length + 2} style="text-align:center; color:#94a3b8; padding:16px;">${tr("pivot.empty")}</td></tr>
            `}
            ${rows.map((r) => html`
              <tr key=${r.val}>
                <td class="pivot-row-hdr" onClick=${() => onSingleRefine(def.rows.field, r.val)} title=${tr("pivot.filterBy", { val: r.val })}>
                  ${r.val}
                </td>
                ${cols.map((c) => {
                  const cell = r.cells[c];
                  const val = cell?.metrics?.[activeMetric.id] ?? null;
                  const intensity = val !== null && maxVal > 0 ? Math.min(0.42, (Number(val) / maxVal) * 0.40 + 0.03) : 0;
                  return html`
                    <td
                      class="td-num pivot-cell"
                      style=${intensity > 0 ? `background: rgba(37, 99, 235, ${intensity.toFixed(3)})` : ""}
                      onClick=${() => cell && onCellClick(def.rows.field, r.val, def.cols.field, c)}
                      title=${cell
                        ? tr("pivot.cellTooltip", {
                            row: r.val,
                            col: c,
                            val: formatValue(val, activeMetric.format, formatOpts),
                            count: formatValue(cell.count, "integer", formatOpts),
                          })
                        : tr("pivot.noRecords")}
                    >
                      ${val !== null ? formatValue(val, activeMetric.format, formatOpts) : "—"}
                    </td>
                  `;
                })}
                <td class="td-num pivot-total-cell">
                  ${formatValue(r.metrics[activeMetric.id], activeMetric.format, formatOpts)}
                </td>
              </tr>
            `)}
          </tbody>
        </table>
      </div>
    </section>
  `;
}
