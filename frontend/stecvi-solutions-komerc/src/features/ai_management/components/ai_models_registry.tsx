import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Pagination } from "../../../shared/components/pagination";
import { useSessionRequest } from "../../../shared/hooks/use_session_request";
import { aiManagementApi } from "../apis/ai_management_api";
import type { ModelComparison } from "../types/ai_management_types";
import { AiModelDetail } from "./ai_model_detail";
import { ModelMetrics } from "./model_metrics";
import { AiCommandConfirmation } from "./ai_command_confirmation";
import { AiCommandJobs } from "./ai_command_jobs";
import { useCommandJobs } from "../hooks/use_command_jobs";

const PAGE_SIZE = 10;
const date = (value: string | null | undefined) => value
  ? new Date(value).toLocaleString("sr-Latn-RS")
  : "Nije dostupno";

function LoadingError({ loading, error }: { loading: boolean; error: string }) {
  if (loading) return <p role="status" className="mt-3">Učitavanje...</p>;
  if (error) return <p role="alert" className="mt-3 rounded-xl bg-red-50 p-4 text-red-800">{error}</p>;
  return null;
}

function ComparisonResult({ query }: { query: string | null }) {
  const load = useCallback(
    (signal: AbortSignal) => aiManagementApi.compareModels(query ?? "", signal),
    [query],
  );
  const comparison = useSessionRequest<ModelComparison>(
    `ai-admin-model-comparison:${query ?? "disabled"}`,
    load,
    Boolean(query),
  );

  if (!query) return null;
  if (comparison.loading || comparison.error) {
    return <LoadingError loading={comparison.loading} error={comparison.error} />;
  }
  if (!comparison.data) return null;

  return <div className="mt-5 space-y-4">
    <p className="rounded-xl bg-blue-50 p-3 text-sm text-yale-blue">
      Oba modela su ponovo ocenjena na istom evaluacionom skupu od <strong>{comparison.data.evaluationExamples}</strong> primera.
    </p>
    <div className="grid gap-4 xl:grid-cols-2">
      <ModelMetrics title={`Model ${comparison.data.leftModel.version}`} metrics={comparison.data.leftMetrics} />
      <ModelMetrics title={`Model ${comparison.data.rightModel.version}`} metrics={comparison.data.rightMetrics} />
    </div>
  </div>;
}

export function AiModelsRegistry() {
  const [modelPage, setModelPage] = useState(0);
  const [datasetPage, setDatasetPage] = useState(0);
  const [activationPage, setActivationPage] = useState(0);
  const [search, setSearch] = useState("");
  const [provenance, setProvenance] = useState("");
  const [decision, setDecision] = useState("");
  const [selectedModel, setSelectedModel] = useState<string | null>(null);
  const [leftModel, setLeftModel] = useState("");
  const [rightModel, setRightModel] = useState("");
  const [comparisonDataset, setComparisonDataset] = useState("");
  const [comparisonQuery, setComparisonQuery] = useState<string | null>(null);
  const [activationModel, setActivationModel] = useState<{ id: string; version: string } | null>(null);
  const [activationReason, setActivationReason] = useState("");
  const [activationBusy, setActivationBusy] = useState(false);
  const [activationError, setActivationError] = useState("");
  const commandJobs = useCommandJobs();
  const refreshedJobs = useRef(new Set<string>());

  const modelQuery = useMemo(() => {
    const query = new URLSearchParams({ page: String(modelPage), size: String(PAGE_SIZE) });
    if (search.trim()) query.set("search", search.trim());
    if (provenance) query.set("provenance", provenance);
    if (decision) query.set("decision", decision);
    return query.toString();
  }, [decision, modelPage, provenance, search]);
  const datasetQuery = useMemo(
    () => new URLSearchParams({ page: String(datasetPage), size: String(PAGE_SIZE) }).toString(),
    [datasetPage],
  );
  const activationQuery = useMemo(
    () => new URLSearchParams({ page: String(activationPage), size: String(PAGE_SIZE) }).toString(),
    [activationPage],
  );

  const loadModels = useCallback((signal: AbortSignal) => aiManagementApi.models(modelQuery, signal), [modelQuery]);
  const loadDatasets = useCallback((signal: AbortSignal) => aiManagementApi.datasets(datasetQuery, signal), [datasetQuery]);
  const loadActivations = useCallback((signal: AbortSignal) => aiManagementApi.activations(activationQuery, signal), [activationQuery]);
  const models = useSessionRequest(`ai-admin-models:${modelQuery}`, loadModels, true);
  const datasets = useSessionRequest(`ai-admin-datasets:${datasetQuery}`, loadDatasets, true);
  const activations = useSessionRequest(`ai-admin-activations:${activationQuery}`, loadActivations, true);

  useEffect(() => {
    const completed = commandJobs.jobs.filter(job => job.id && job.type === "MODEL_ACTIVATION" && job.status === "COMPLETED" && !refreshedJobs.current.has(job.id));
    if (completed.length === 0) return;
    completed.forEach(job => { if (job.id) refreshedJobs.current.add(job.id); });
    models.reload();
    activations.reload();
  }, [activations, commandJobs.jobs, models]);

  const availableModels = models.data?.content ?? [];
  const availableDatasets = datasets.data?.content.filter(item => item.evaluationManifestComplete) ?? [];
  const resetModelPage = () => {
    setModelPage(0);
    setSelectedModel(null);
    setComparisonQuery(null);
  };
  const compare = () => {
    if (!leftModel || !rightModel || !comparisonDataset || leftModel === rightModel) return;
    setComparisonQuery(new URLSearchParams({
      left: leftModel,
      right: rightModel,
      dataset: comparisonDataset,
    }).toString());
  };
  const activate = async () => {
    if (!activationModel || activationBusy || !activationReason.trim()) return;
    setActivationBusy(true); setActivationError("");
    try {
      const accepted = await aiManagementApi.activateModel(activationModel.id, activationReason.trim(), crypto.randomUUID());
      commandJobs.addJob(accepted.jobId);
      setActivationModel(null); setActivationReason("");
    } catch (requestError) {
      setActivationError(requestError instanceof Error ? requestError.message : "Aktivacija nije poslata.");
    } finally { setActivationBusy(false); }
  };

  return <div className="space-y-10">
    <section>
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div><h2 className="text-xl font-bold text-yale-blue">Registar modela</h2><p className="mt-1 text-sm text-graphite/65">Stvarni modeli, odluke promocije i sačuvani skupovi podataka.</p></div>
        <div className="grid gap-2 sm:grid-cols-3">
          <label className="text-sm">Pretraga<input value={search} onChange={event => { setSearch(event.target.value); resetModelPage(); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2" placeholder="Verzija modela" /></label>
          <label className="text-sm">Poreklo<select value={provenance} onChange={event => { setProvenance(event.target.value); resetModelPage(); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2"><option value="">Sva porekla</option><option>PRODUCTION</option><option>SYNTHETIC_DEMO</option><option>UNVERIFIED</option></select></label>
          <label className="text-sm">Odluka<select value={decision} onChange={event => { setDecision(event.target.value); resetModelPage(); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2"><option value="">Sve odluke</option><option>PROMOTED</option><option>REJECTED</option><option>KEPT_ACTIVE_MODEL</option></select></label>
        </div>
      </div>
      <LoadingError loading={models.loading} error={models.error} />
      {models.data && models.data.content.length === 0 && <p className="mt-4 rounded-xl bg-slate-50 p-5">Nijedan AI model još nije treniran ili aktiviran.</p>}
      {models.data && models.data.content.length > 0 && <>
        <div className="mt-4 overflow-x-auto rounded-xl border border-dust-grey bg-white"><table className="w-full min-w-[1000px] text-left text-sm"><thead className="bg-slate-50"><tr><th className="p-3">Verzija</th><th className="p-3">Treniran</th><th className="p-3">Poreklo</th><th className="p-3">Status</th><th className="p-3">Odluka</th><th className="p-3">Poređenje</th><th className="p-3">Detalji</th><th className="p-3">Akcija</th></tr></thead><tbody>{models.data.content.map(model => <tr key={model.id} className="border-t border-dust-grey"><td className="p-3 font-bold text-yale-blue">{model.version}</td><td className="p-3">{date(model.trainedAt)}</td><td className="p-3">{model.provenance}</td><td className="p-3">{model.active ? "AKTIVAN" : "NEAKTIVAN"}<span className="block text-xs text-graphite/60">{model.eligible ? "Ispunjava uslove" : "Ne ispunjava uslove"}</span></td><td className="max-w-xs p-3">{model.promotionDecision ?? "Nije dostupna"}<span className="block text-xs text-graphite/60">{model.promotionReason ?? "Razlog nije sačuvan"}</span></td><td className="p-3">{model.comparedModelVersion ?? "Nije dostupno"}</td><td className="p-3"><button type="button" className="font-semibold text-yale-blue underline" onClick={() => setSelectedModel(model.id)}>Otvori detalj</button></td><td className="p-3">{!model.active && model.eligible ? <button type="button" className="rounded-lg bg-yale-blue px-3 py-2 font-semibold text-white" onClick={() => { setActivationModel({ id: model.id, version: model.version }); setActivationReason(""); setActivationError(""); }}>Aktiviraj model</button> : <span className="text-xs text-graphite/55">Nije dostupno</span>}</td></tr>)}</tbody></table></div>
        <Pagination currentPage={models.data.pageNumber + 1} totalPages={models.data.totalPages} onChange={page => { setModelPage(page - 1); setSelectedModel(null); }} />
      </>}
      {selectedModel && <section className="mt-6 rounded-2xl border-2 border-yale-blue/20 bg-slate-50 p-4"><div className="mb-4 flex justify-end"><button type="button" className="rounded-lg border border-dust-grey bg-white px-3 py-2 font-semibold" onClick={() => setSelectedModel(null)}>Zatvori detalj</button></div><AiModelDetail id={selectedModel} /></section>}
    </section>

    <section className="rounded-2xl border border-dust-grey bg-white p-5">
      <h2 className="text-xl font-bold text-yale-blue">Poređenje modela</h2>
      <p className="mt-1 text-sm text-graphite/65">Poređenje je moguće samo na istom sačuvanom evaluacionom skupu. Prikazani su modeli i skupovi sa trenutnih stranica registara.</p>
      <div className="mt-4 grid gap-3 lg:grid-cols-4">
        <label className="text-sm">Levi model<select value={leftModel} onChange={event => { setLeftModel(event.target.value); setComparisonQuery(null); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2"><option value="">Izaberite model</option>{availableModels.map(model => <option key={model.id} value={model.id}>{model.version}</option>)}</select></label>
        <label className="text-sm">Desni model<select value={rightModel} onChange={event => { setRightModel(event.target.value); setComparisonQuery(null); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2"><option value="">Izaberite model</option>{availableModels.map(model => <option key={model.id} value={model.id}>{model.version}</option>)}</select></label>
        <label className="text-sm">Evaluacioni skup<select value={comparisonDataset} onChange={event => { setComparisonDataset(event.target.value); setComparisonQuery(null); }} className="mt-1 w-full rounded-lg border border-dust-grey p-2"><option value="">Izaberite skup</option>{availableDatasets.map(dataset => <option key={dataset.fingerprint} value={dataset.fingerprint}>{dataset.fingerprint}</option>)}</select></label>
        <button type="button" onClick={compare} disabled={!leftModel || !rightModel || !comparisonDataset || leftModel === rightModel} className="self-end rounded-xl bg-yale-blue px-4 py-2.5 font-semibold text-white disabled:cursor-not-allowed disabled:opacity-40">Uporedi</button>
      </div>
      {leftModel && leftModel === rightModel && <p role="alert" className="mt-2 text-sm text-red-700">Izaberite dva različita modela.</p>}
      <ComparisonResult query={comparisonQuery} />
    </section>

    <section>
      <h2 className="text-xl font-bold text-yale-blue">Vremenska linija aktivacija</h2>
      <LoadingError loading={activations.loading} error={activations.error} />
      {activations.data && <>{activations.data.content.length === 0 ? <p className="mt-3 rounded-xl bg-slate-50 p-4">Nema sačuvanih aktivacija modela.</p> : <div className="mt-4 space-y-3">{activations.data.content.map(item => <article key={item.id} className="rounded-xl border border-dust-grey bg-white p-4"><div className="flex flex-wrap items-center justify-between gap-2"><h3 className="font-bold text-yale-blue">Model {item.modelVersion}</h3><span className="text-sm">{date(item.activatedAt)} — {item.deactivatedAt ? date(item.deactivatedAt) : "aktivno"}</span></div><dl className="mt-3 grid gap-2 text-sm sm:grid-cols-2 lg:grid-cols-4"><div><dt>Prethodni model</dt><dd className="font-semibold">{item.previousModelVersion ?? "Nije dostupan"}</dd></div><div><dt>Zamenski model</dt><dd className="font-semibold">{item.replacementModelVersion ?? "Nije dostupan"}</dd></div><div><dt>Radnja</dt><dd className="font-semibold">{item.actionType ?? "Nije dostupna"}</dd></div><div><dt>Izvršilac</dt><dd className="font-semibold">{item.actorName ?? "Nije dostupan"}</dd></div></dl><p className="mt-3 text-sm">{item.reason}</p></article>)}</div>}<Pagination currentPage={activations.data.pageNumber + 1} totalPages={activations.data.totalPages} onChange={page => setActivationPage(page - 1)} /></>}
    </section>

    <section>
      <h2 className="text-xl font-bold text-yale-blue">Istorija skupova za trening</h2>
      <LoadingError loading={datasets.loading} error={datasets.error} />
      {datasets.data && <>{datasets.data.content.length === 0 ? <p className="mt-3 rounded-xl bg-slate-50 p-4">Nema sačuvanih skupova podataka.</p> : <div className="mt-4 overflow-x-auto rounded-xl border border-dust-grey bg-white"><table className="w-full min-w-[980px] text-left text-sm"><thead className="bg-slate-50"><tr><th className="p-3">Otisak</th><th className="p-3">Status</th><th className="p-3">Primeri</th><th className="p-3">Klase</th><th className="p-3">Period snimaka</th><th className="p-3">Pokušaji</th><th className="p-3">Odluka</th><th className="p-3">Manifest</th></tr></thead><tbody>{datasets.data.content.map(dataset => <tr key={dataset.fingerprint} className="border-t border-dust-grey"><td className="max-w-[230px] break-all p-3 font-mono text-xs">{dataset.fingerprint}</td><td className="p-3 font-semibold">{dataset.status}</td><td className="p-3">{dataset.matureCount} ukupno<span className="block text-xs">{dataset.trainingCount} trening · {dataset.evaluationCount} evaluacija</span></td><td className="p-3">{dataset.classDistribution.join(" / ")}</td><td className="p-3">{date(dataset.firstSnapshotAt)}<span className="block">{date(dataset.lastSnapshotAt)}</span></td><td className="p-3">{dataset.attempts}</td><td className="max-w-xs p-3">{dataset.decisionReason ?? "Nije dostupna"}</td><td className="p-3">{dataset.evaluationManifestComplete ? "Dostupan" : "Nije dostupan"}</td></tr>)}</tbody></table></div>}<Pagination currentPage={datasets.data.pageNumber + 1} totalPages={datasets.data.totalPages} onChange={page => setDatasetPage(page - 1)} /></>}
    </section>
    <AiCommandJobs jobs={commandJobs.jobs} error={commandJobs.error} />
    {activationModel && <AiCommandConfirmation title={`Aktivirati model ${activationModel.version}?`} description="Aktivacija zaobilazi samo poređenje učinka sa trenutnim modelom. Podobnost, kompatibilnost, integritet artefakta, zaključavanje i audit ostaju obavezni." requireReason reason={activationReason} busy={activationBusy} error={activationError} onReasonChange={setActivationReason} onConfirm={() => void activate()} onCancel={() => { if (!activationBusy) setActivationModel(null); }} />}
  </div>;
}
