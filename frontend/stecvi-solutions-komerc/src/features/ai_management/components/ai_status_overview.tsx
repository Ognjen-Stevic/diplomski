import { useCallback, useState } from "react";
import { aiManagementApi } from "../apis/ai_management_api";
import { useSessionRequest } from "../../../shared/hooks/use_session_request";
import type { Capacity, QueueStatus } from "../types/ai_management_types";
import { AiLifecycleActions } from "./ai_lifecycle_actions";

const date = (value: string | null) => value ? new Date(value).toLocaleString("sr-Latn-RS") : "Podatak nije dostupan";

function Metric({ label, value, note }: { label: string; value: string | number; note?: string }) {
  return <div className="rounded-xl border border-dust-grey bg-white p-4"><p className="text-sm text-graphite/65">{label}</p><p className="mt-1 text-xl font-bold text-yale-blue">{value}</p>{note && <p className="mt-1 text-xs text-graphite/60">{note}</p>}</div>;
}

function Queue({ title, value }: { title: string; value: QueueStatus }) {
  return <section className="rounded-xl border border-dust-grey bg-white p-4"><h3 className="font-bold text-yale-blue">{title}</h3><dl className="mt-3 grid grid-cols-3 gap-2 text-sm"><div><dt>Na čekanju</dt><dd className="font-bold">{value.pending}</dd></div><div><dt>U obradi</dt><dd className="font-bold">{value.processing}</dd></div><div><dt>Neuspešno</dt><dd className="font-bold text-red-700">{value.failed}</dd></div></dl><p className="mt-2 text-xs text-graphite/60">Najstarija stavka: {date(value.oldestPending)}</p></section>;
}

function CapacityBar({ title, value }: { title: string; value: Capacity }) {
  const width = Math.min(100, value.percentage);
  return <div className="rounded-xl border border-dust-grey bg-white p-4"><div className="flex justify-between gap-3"><h3 className="font-bold text-yale-blue">{title}</h3><span className={value.warning ? "font-bold text-amber-700" : "text-graphite/70"}>{value.current.toLocaleString("sr-Latn-RS")} / {value.limit.toLocaleString("sr-Latn-RS")}</span></div><div className="mt-3 h-3 overflow-hidden rounded-full bg-slate-100"><div className={`h-full ${value.warning ? "bg-amber-500" : "bg-stormy-teal"}`} style={{ width: `${width}%` }} /></div><p className="mt-2 text-xs text-graphite/60">{value.percentage.toFixed(1)}%{value.warning ? " — upozorenje: iskorišćeno je najmanje 80% kapaciteta" : ""}</p></div>;
}

function ClassDistribution({ title, values }: { title: string; values: number[] | null }) {
  const labels = ["LOW", "MEDIUM", "HIGH"];
  return <div className="rounded-xl border border-dust-grey bg-white p-4"><h3 className="font-bold text-yale-blue">{title}</h3>{values && values.length >= 3 ? <dl className="mt-3 grid grid-cols-3 gap-2 text-sm">{labels.map((label, index) => <div key={label}><dt className="text-graphite/65">{label}</dt><dd className="font-bold">{values[index]}</dd></div>)}</dl> : <p className="mt-3 text-sm text-graphite/65">Raspodela još nije izračunata.</p>}</div>;
}

export function AiStatusOverview() {
  const load = useCallback((signal: AbortSignal) => aiManagementApi.status(signal), []);
  const query = useSessionRequest("ai-admin-status", load, true);
  const [busyIssue, setBusyIssue] = useState<number | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  if (query.loading) return <p role="status">Učitavanje stanja AI podsistema...</p>;
  if (query.error) return <p role="alert" className="rounded-xl bg-red-50 p-4 text-red-800">{query.error} <button className="font-bold underline" onClick={query.reload}>Pokušaj ponovo</button></p>;
  const data = query.data;
  if (!data) return <p>Nema dostupnih podataka o AI podsistemu.</p>;
  const statusColor = data.operationalStatus === "RUNNING" ? "bg-green-100 text-green-800" : data.operationalStatus === "DEGRADED" ? "bg-amber-100 text-amber-900" : "bg-slate-100 text-slate-700";
  return <div className="space-y-6">
    <AiLifecycleActions />
    <section className="rounded-2xl border border-dust-grey bg-white p-5"><div className="flex flex-wrap items-center gap-3"><h2 className="text-xl font-bold text-yale-blue">Stanje AI podsistema</h2><span className={`rounded-full px-3 py-1 text-sm font-bold ${statusColor}`}>{data.operationalStatus}</span></div><p className="mt-3 text-graphite">{data.operationalExplanation}</p><p className={`mt-2 text-sm ${data.heartbeatStale ? "font-semibold text-amber-800" : "text-graphite/65"}`}>Poslednji heartbeat: {date(data.schedulerHeartbeatAt)}{data.heartbeatStale ? " — heartbeat je zastareo" : ""}</p></section>
    <section><h2 className="mb-3 text-lg font-bold text-yale-blue">Aktivni model</h2>{data.activeModel ? <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4"><Metric label="Verzija" value={data.activeModel.version} note={data.activeModel.provenance} /><Metric label="Aktiviran" value={date(data.activeModel.activatedAt)} /><Metric label="Macro-F1" value={data.activeModel.macroF1 === null ? "Nije dostupno" : data.activeModel.macroF1.toFixed(3)} /><Metric label="Odziv po klasama" value={Object.entries(data.activeModel.recall).map(([key, value]) => `${key}: ${value.toFixed(2)}`).join(" · ") || "Nije dostupno"} /></div> : <p className="rounded-xl bg-amber-50 p-4 text-amber-900">AI model nije dostupan. Kupci sa dovoljnim podacima trenutno ne mogu dobiti procenu rizika.</p>}</section>
    <section><h2 className="mb-3 text-lg font-bold text-yale-blue">Poslednje izvršavanje</h2><div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4"><Metric label="Obrada trebovanja" value={date(data.lastCaptureAt)} /><Metric label="Dnevni snapshot" value={date(data.lastSnapshotAt)} /><Metric label="Osvežavanje procena" value={date(data.lastAssessmentRefreshAt)} /><Metric label="Provera uslova" value={date(data.lastEligibilityCheckAt)} /><Metric label="Stvarni pokušaj treninga" value={date(data.lastTrainingAttemptAt)} note={data.lastTrainingOutcome ?? "Ishod nije dostupan"} /><Metric label="Odluka o aktivaciji" value={data.lastPromotionDecision ?? "Nije dostupna"} note={data.lastPromotionReason ?? undefined} /><Metric label="Sledeći snapshot" value={date(data.nextSnapshotAt)} /><Metric label="Sledeća provera/trening" value={date(data.nextTrainingAt)} /></div></section>
    <div className="grid gap-4 lg:grid-cols-2"><Queue title="Red za obradu trebovanja" value={data.outbox} /><Queue title="Red za procene" value={data.assessments} /></div>
    <section className="rounded-2xl border border-dust-grey bg-white p-5"><h2 className="text-lg font-bold text-yale-blue">Spremnost za trening</h2><div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-4"><Metric label="Sazreli primeri" value={data.readiness.eligibleSamples} /><Metric label="Novi sazreli primeri" value={data.readiness.newMatureSamples} /><Metric label="Trening deo" value={data.readiness.trainingSamples ?? "Nije izračunato"} /><Metric label="Evaluacioni deo" value={data.readiness.evaluationSamples ?? "Nije izračunato"} /></div><div className="mt-3 grid gap-3 lg:grid-cols-3"><ClassDistribution title="Ukupna raspodela klasa" values={data.readiness.classDistribution.length >= 3 ? data.readiness.classDistribution : null} /><ClassDistribution title="Raspodela u trening delu" values={data.readiness.trainingClassDistribution} /><ClassDistribution title="Raspodela u evaluacionom delu" values={data.readiness.evaluationClassDistribution} /></div><p className="mt-3 text-sm text-graphite/70">{data.readiness.explanation}</p>{data.readiness.missingPrerequisites.length > 0 ? <ul className="mt-3 list-disc space-y-1 pl-5 text-sm text-amber-900">{data.readiness.missingPrerequisites.map((item) => <li key={item}>{item}</li>)}</ul> : <p className="mt-3 text-sm font-semibold text-green-700">Nisu utvrđeni nedostajući preduslovi.</p>}</section>
    <section><h2 className="mb-3 text-lg font-bold text-yale-blue">Kapacitet</h2><div className="grid gap-4 lg:grid-cols-2"><CapacityBar title="Snapshot zapisi" value={data.snapshots} /><CapacityBar title="Opservacije porudžbina" value={data.observations} /></div></section>
    <section><h2 className="mb-3 text-lg font-bold text-yale-blue">Operativni problemi</h2>{actionError && <p role="alert" className="mb-3 rounded-xl bg-red-50 p-3 text-red-800">{actionError}</p>}{data.issues.length === 0 ? <p className="rounded-xl bg-green-50 p-4 text-green-800">Nema otvorenih operativnih problema.</p> : <ul className="space-y-3">{data.issues.map((issue) => <li key={issue.id} className="rounded-xl border border-amber-200 bg-amber-50 p-4 text-amber-950"><div className="flex flex-wrap items-start justify-between gap-3"><div><p className="font-bold">{issue.area}</p><p className="mt-1 text-sm">{issue.error}</p><p className="mt-2 text-xs">Prvi put: {date(issue.occurredAt)} · Poslednji put: {date(issue.lastSeenAt)} · Ponavljanja: {issue.occurrenceCount}</p></div>{issue.acknowledgedAt ? <span className="rounded-full bg-white px-3 py-1 text-xs font-bold">Viđeno {date(issue.acknowledgedAt)}</span> : <button disabled={busyIssue === issue.id} className="rounded-lg bg-yale-blue px-3 py-2 text-sm font-semibold text-white disabled:opacity-60" onClick={async () => { setBusyIssue(issue.id); setActionError(null); try { await aiManagementApi.acknowledge(issue.id); query.reload(); } catch (error) { setActionError(error instanceof Error ? error.message : "Potvrda problema nije sačuvana."); } finally { setBusyIssue(null); } }}>{busyIssue === issue.id ? "Čuvanje..." : "Potvrdi da je viđeno"}</button>}</div></li>)}</ul>}</section>
  </div>;
}
