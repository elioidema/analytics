import { html, useEffect, useRef } from "../../vendor/htm-preact.mjs";
import { formatValue } from "../metrics.js";

export function ChartCard({ chart, onBucketClick }) {
  const containerRef = useRef(null);
  const instanceRef = useRef(null);

  useEffect(() => {
    if (!containerRef.current || !window.echarts) return;
    const inst = window.echarts.init(containerRef.current);
    instanceRef.current = inst;
    const onResize = () => inst.resize();
    window.addEventListener("resize", onResize);
    return () => {
      window.removeEventListener("resize", onResize);
      inst.dispose();
      instanceRef.current = null;
    };
  }, []);

  useEffect(() => {
    const inst = instanceRef.current;
    if (!inst) return;

    const { def, buckets } = chart;
    const labels = buckets.map((b) => b.label);
    const hasSecondAxis = (def.metrics || []).some((m) => m.yAxisIndex === 1);

    const series = (def.metrics || []).map((m, idx) => ({
      name: m.label || m.id,
      type: def.type === "line" ? "line" : "bar",
      smooth: def.type === "line",
      yAxisIndex: m.yAxisIndex || 0,
      data: buckets.map((b) => b.metrics[m.id] ?? 0),
      itemStyle: {
        color: idx === 0 ? "#2563eb" : "#0ea5e9",
        borderRadius: def.type === "bar" ? [4, 4, 0, 0] : 0,
      },
      areaStyle: def.type === "line" && idx === 0 ? { color: "rgba(37, 99, 235, 0.10)" } : undefined,
    }));

    const yAxis = [
      {
        type: "value",
        axisLabel: {
          fontSize: 11,
          color: "#64748b",
          formatter: (v) => formatValue(v, def.metrics?.[0]?.format || "number"),
        },
        splitLine: { lineStyle: { color: "#f1f5f9" } },
      },
    ];
    if (hasSecondAxis) {
      const m1 = def.metrics.find((m) => m.yAxisIndex === 1);
      yAxis.push({
        type: "value",
        axisLabel: {
          fontSize: 11,
          color: "#64748b",
          formatter: (v) => formatValue(v, m1?.format || "number"),
        },
        splitLine: { show: false },
      });
    }

    inst.setOption(
      {
        animationDuration: 220,
        tooltip: {
          trigger: "axis",
          valueFormatter: (val) => formatValue(val, def.metrics?.[0]?.format || "number"),
        },
        legend: series.length > 1 ? { bottom: 0, textStyle: { fontSize: 11 } } : undefined,
        grid: { left: 64, right: hasSecondAxis ? 64 : 18, top: 18, bottom: series.length > 1 ? 42 : 34 },
        xAxis: {
          type: "category",
          data: labels,
          axisLabel: { fontSize: 11, color: "#475569", rotate: def.type === "bar" ? 22 : 0 },
        },
        yAxis,
        series,
      },
      true
    );

    inst.off("click");
    inst.on("click", (params) => {
      const bucket = buckets[params.dataIndex];
      if (bucket && onBucketClick) onBucketClick(def, bucket);
    });
  }, [chart, onBucketClick]);

  return html`
    <div class="card">
      <div class="card-header">
        <span>${chart.def.title}</span>
        <span style="font-size:11px; color:#64748b; font-weight:400;">Click to refine</span>
      </div>
      <div class="chart-canvas" ref=${containerRef}></div>
    </div>
  `;
}
