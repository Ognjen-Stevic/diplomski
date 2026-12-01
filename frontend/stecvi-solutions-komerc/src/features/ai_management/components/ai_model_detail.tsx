import { useCallback, useState } from "react";
import { Download } from "lucide-react";
import { useSessionRequest } from "../../../shared/hooks/use_session_request";
import { aiManagementApi } from "../apis/ai_management_api";
import { DecisionTreeView } from "./decision_tree_view";
import { ModelMetrics } from "./model_metrics";

const date = (value: string | null | undefined) => value ? new Date(value).toLocaleString("sr-Latn-RS") : "Nije dostupno";

export function AiModelDetail({ id }: { id: string }) {
  const [exporting, setExporting] = useState<string | null>(null);
  const [exportError, setExportError] = useState("");
  const load = useCallback((signal: AbortSignal) => aiManagementApi.model(id, signal), [id]);
  const query = useSessionRequest(`ai-admin-model:${id}`, load, true);
  if (query.loading) return <p role="status">Učitavanje detalja modela...</p>;
  if (query.error) return <p role="alert" className="rounded-xl bg-red-50 p-4 text-red-800">{query.error}</p>;
  if (!query.data) return null;
  const data = query.data;
  const download = async (format: "csv" | "pdf") => { setExporting(format); setExportError(""); try { await aiManagementApi.downloadModel(id, format); } catch (error) { setExportError(error instanceof Error ? error.message : "Metrike modela nisu preuzete."); } finally { setExporting(null); } };
  return <div className="space-y-5">
    <section className="rounded-xl border border-dust-grey bg-white p-5">
      <div className="flex flex-wrap items-center gap-3"><h3 className="text-xl font-bold text-yale-blue">Model {data.model.version}</h3>{data.model.active && <span className="rounded-full bg-green-100 px-3 py-1 text-xs font-bold text-green-800">AKTIVAN</span>}<span className="rounded-full bg-slate-100 px-3 py-1 text-xs font-bold">{data.model.provenance}</span></div>
      <dl className="mt-4 grid gap-3 text-sm sm:grid-cols-2 lg:grid-cols-4"><div><dt>Treniran</dt><dd className="font-semibold">{date(data.model.trainedAt)}</dd></div><div><dt>Odluka</dt><dd className="font-semibold">{data.model.promotionDecision ?? "Nije dostupna"}</dd></div><div><dt>Poređen sa</dt><dd className="font-semibold">{data.model.comparedModelVersion ?? "Nije dostupno"}</dd></div><div><dt>Otisak skupa</dt><dd className="break-all font-mono text-xs">{data.model.datasetFingerprint ?? "Nije dostupan"}</dd></div></dl>
      <p className="mt-3 text-sm">{data.model.promotionReason ?? "Razlog odluke nije sačuvan."}</p>
      <div className="mt-4 flex flex-wrap gap-2"><button type="button" disabled={exporting !== null} onClick={() => void download("csv")} className="inline-flex items-center gap-2 rounded-lg bg-yale-blue px-3 py-2 text-sm font-semibold text-white disabled:opacity-50"><Download className="h-4 w-4" />{exporting === "csv" ? "Preuzimanje..." : "Metrike CSV"}</button><button type="button" disabled={exporting !== null} onClick={() => void download("pdf")} className="inline-flex items-center gap-2 rounded-lg border border-yale-blue px-3 py-2 text-sm font-semibold text-yale-blue disabled:opacity-50"><Download className="h-4 w-4" />{exporting === "pdf" ? "Preuzimanje..." : "Metrike PDF"}</button></div>
      {exportError && <p role="alert" className="mt-2 text-sm text-red-700">{exportError}</p>}
    </section>
    {data.unavailableInformation.length > 0 && <section className="rounded-xl bg-amber-50 p-4 text-sm text-amber-950"><h4 className="font-bold">Istorijski podaci koji nisu dostupni</h4><ul className="mt-2 list-disc space-y-1 pl-5">{data.unavailableInformation.map(item => <li key={item}>{item}</li>)}</ul></section>}
    {data.evaluation && <section className="space-y-4"><div className="rounded-xl border border-dust-grey bg-white p-4"><h4 className="font-bold text-yale-blue">Evaluacija</h4><dl className="mt-3 grid gap-3 text-sm sm:grid-cols-2 lg:grid-cols-4"><div><dt>Trening primeri</dt><dd className="font-bold">{data.evaluation.trainingCount}</dd></div><div><dt>Početak evaluacije</dt><dd>{date(data.evaluation.evaluationStart)}</dd></div><div><dt>Ishodi treninga do</dt><dd>{date(data.evaluation.trainOutcomeEnd)}</dd></div><div><dt>Posmatrano do</dt><dd>{date(data.evaluation.observedThrough)}</dd></div></dl><p className="mt-3 text-sm">{data.evaluation.reason}</p><p className="mt-1 text-xs text-graphite/60">{data.evaluation.algorithm}</p></div><div className="grid gap-4 xl:grid-cols-2"><ModelMetrics title="Model" metrics={data.evaluation.model} /><ModelMetrics title="Osnovni model" metrics={data.evaluation.baseline} />{data.incumbentMetrics && <ModelMetrics title="Tada aktivni model" metrics={data.incumbentMetrics} />}</div></section>}
    <section className="rounded-xl border border-dust-grey bg-white p-4"><h4 className="font-bold text-yale-blue">Konfiguracija modela</h4>{data.configuration ? <dl className="mt-3 grid gap-3 text-sm sm:grid-cols-2 lg:grid-cols-3">{Object.entries(data.configuration).map(([key, value]) => <div key={key}><dt className="text-graphite/60">{key}</dt><dd className="font-semibold">{String(value)}</dd></div>)}</dl> : <p className="mt-2 text-sm">Konfiguracija nije sačuvana.</p>}</section>
    {data.tree ? <DecisionTreeView tree={data.tree} /> : <p className="rounded-xl bg-amber-50 p-4 text-amber-900">{data.treeUnavailableReason ?? "Stablo nije dostupno."}</p>}
  </div>;
}
