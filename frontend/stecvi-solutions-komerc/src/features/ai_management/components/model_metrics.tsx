import type { MetricSet } from "../types/ai_management_types";

const CLASSES = ["LOW", "MEDIUM", "HIGH"];
const decimal = (value: number | undefined) => value === undefined ? "—" : value.toFixed(3);

export function ModelMetrics({ title, metrics }: { title: string; metrics: MetricSet }) {
  return <section className="rounded-xl border border-dust-grey bg-white p-4">
    <div className="flex flex-wrap items-center justify-between gap-2">
      <h4 className="font-bold text-yale-blue">{title}</h4>
      <span className="text-sm">Macro-F1: <strong>{decimal(metrics.macroF1)}</strong></span>
    </div>
    <p className="mt-1 text-xs text-graphite/60">Evaluacioni primeri: {metrics.count}</p>
    <div className="mt-4 overflow-x-auto">
      <table className="w-full min-w-[480px] text-left text-sm">
        <thead><tr className="border-b border-dust-grey"><th className="p-2">Klasa</th><th className="p-2">Preciznost</th><th className="p-2">Odziv</th><th className="p-2">F1</th><th className="p-2">Primeri</th></tr></thead>
        <tbody>{CLASSES.map((label, index) => <tr key={label} className="border-b border-dust-grey/60"><th className="p-2">{label}</th><td className="p-2">{decimal(metrics.precision[index])}</td><td className="p-2">{decimal(metrics.recall[index])}</td><td className="p-2">{decimal(metrics.f1[index])}</td><td className="p-2">{metrics.distribution[index] ?? "—"}</td></tr>)}</tbody>
      </table>
    </div>
    <h5 className="mt-5 font-semibold text-yale-blue">Matrica zabune</h5>
    <p className="text-xs text-graphite/60">Redovi su stvarne, a kolone predviđene klase.</p>
    <div className="mt-2 overflow-x-auto"><table className="min-w-[360px] text-center text-sm"><thead><tr><th className="p-2">Stvarno \ Predviđeno</th>{CLASSES.map(label => <th key={label} className="p-2">{label}</th>)}</tr></thead><tbody>{CLASSES.map((label, row) => <tr key={label}><th className="p-2 text-left">{label}</th>{CLASSES.map((column, col) => <td key={column} className={`border border-dust-grey p-3 ${row === col ? "bg-green-50 font-bold text-green-800" : "bg-slate-50"}`}>{metrics.confusion[row]?.[col] ?? "—"}</td>)}</tr>)}</tbody></table></div>
  </section>;
}
