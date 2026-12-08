import { html, useState } from "../../vendor/htm-preact.mjs";
import { formatValue } from "../metrics.js";

export function PivotCard({ pivot, onCellClick, onSingleRefine, onEditYaml }) {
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
        <div>
          <span>${def.title}</span>
          <span style="margin-left:8px; font-size:11px; color:#64748b; font-weight:400;">
            ${def.rows.label || def.rows.field} × ${def.cols.label || def.cols.field} (click cell to cross-filter)
          </span>
        </div>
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
            <button class="yaml-edit-btn" onClick=${onEditYaml} title="Edit this pivot's YAML">YAML</button>
          `}
        </div>
      </div>
      <div class="table-wrap">
        <table class="pivot-table">
          <thead>
            <tr>
              <th>${def.rows.label || def.rows.field}</th>
              ${cols.map((c) => html`
                <th class="td-num pivot-hdr-click" onClick=${() => onSingleRefine(def.cols.field, c)} title="Filter by ${c}">
                  ${c}
                </th>
              `)}
              <th class="td-num pivot-total-hdr">Total</th>
            </tr>
          </thead>
          <tbody>
            ${rows.length === 0 && html`
              <tr><td colspan=${cols.length + 2} style="text-align:center; color:#94a3b8; padding:16px;">No matching cross-tab data</td></tr>
            `}
            ${rows.map((r) => html`
              <tr key=${r.val}>
                <td class="pivot-row-hdr" onClick=${() => onSingleRefine(def.rows.field, r.val)} title="Filter by ${r.val}">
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
                      title=${cell ? `${r.val} × ${c}: ${formatValue(val, activeMetric.format)} (${cell.count.toLocaleString()} rows)` : "No records"}
                    >
                      ${val !== null ? formatValue(val, activeMetric.format) : "—"}
                    </td>
                  `;
                })}
                <td class="td-num pivot-total-cell">
                  ${formatValue(r.metrics[activeMetric.id], activeMetric.format)}
                </td>
              </tr>
            `)}
          </tbody>
        </table>
      </div>
    </section>
  `;
}
