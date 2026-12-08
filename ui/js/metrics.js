export function formatValue(val, fmt = "number") {
  if (val === null || val === undefined || Number.isNaN(val)) return "—";
  switch (fmt) {
    case "integer":
      return Math.round(Number(val)).toLocaleString("en-US");
    case "currency": {
      const n = Number(val);
      if (Math.abs(n) >= 1e9) return `$${(n / 1e9).toFixed(2)}B`;
      if (Math.abs(n) >= 1e6) return `$${(n / 1e6).toFixed(2)}M`;
      if (Math.abs(n) >= 1e4) return `$${(n / 1e3).toFixed(1)}K`;
      return n.toLocaleString("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 2 });
    }
    case "currency_full":
      return Number(val).toLocaleString("en-US", { style: "currency", currency: "USD", maximumFractionDigits: 2 });
    case "percent":
      return `${(Number(val) * 100).toFixed(1)}%`;
    case "date":
      return String(val).slice(0, 10);
    case "number": {
      const n = Number(val);
      if (Math.abs(n) >= 1e6) return `${(n / 1e6).toFixed(2)}M`;
      return n.toLocaleString("en-US", { maximumFractionDigits: 2 });
    }
    default:
      return String(val);
  }
}

/**
 * Parses a simple derived binary ratio expression such as
 * "sum(num_profit) / sum(num_revenue)" into left/op/right Solr aggregation expressions.
 */
export function parseDerivedExpr(derived) {
  const m = String(derived).trim().match(/^(.+?)\s*([+\-*/])\s*(.+)$/);
  if (!m) return null;
  return { left: m[1].trim(), op: m[2], right: m[3].trim() };
}

export function evalDerived(parsed, leftVal, rightVal) {
  const a = Number(leftVal ?? 0);
  const b = Number(rightVal ?? 0);
  switch (parsed.op) {
    case "+": return a + b;
    case "-": return a - b;
    case "*": return a * b;
    case "/": return b === 0 ? 0 : a / b;
    default: return 0;
  }
}
