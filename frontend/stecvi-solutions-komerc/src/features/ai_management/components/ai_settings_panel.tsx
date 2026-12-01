import { useCallback, useMemo, useState } from "react";
import { PauseCircle, PlayCircle, RotateCcw, Save } from "lucide-react";
import { useSessionRequest } from "../../../shared/hooks/use_session_request";
import { aiManagementApi } from "../apis/ai_management_api";
import type { AiSchedulePreview, AiSetting, AiSettingHistory } from "../types/ai_management_types";
import { AiCommandConfirmation } from "./ai_command_confirmation";

type Data = { settings: AiSetting[]; history: AiSettingHistory[]; schedule: AiSchedulePreview };
type Pending =
  | { kind: "update"; setting: AiSetting; value: string }
  | { kind: "reset"; setting: AiSetting }
  | { kind: "pause"; scope: "TRAINING" | "SNAPSHOTS" | "ALL"; paused: boolean; label: string };

const groups = ["Trening", "Uslovi za aktivaciju", "Procena", "Raspored", "Performanse"];
const date = (value: string | null) => value ? new Date(value).toLocaleString("sr-Latn-RS") : "Nije menjano";

function validate(setting: AiSetting, value: string) {
  if (!value.trim()) return "Vrednost je obavezna.";
  if (setting.dataType === "INTEGER" || setting.dataType === "DECIMAL") {
    const number = Number(value);
    if (!Number.isFinite(number)) return "Unesite ispravan broj.";
    if (setting.minimum !== null && number < Number(setting.minimum)) return `Minimum je ${setting.minimum}.`;
    if (setting.maximum !== null && number > Number(setting.maximum)) return `Maksimum je ${setting.maximum}.`;
  }
  if (setting.dataType === "ENUM" && !setting.allowedValues.includes(value.toUpperCase())) return "Vrednost nije podržana.";
  return "";
}

export function AiSettingsPanel() {
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [pending, setPending] = useState<Pending | null>(null);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [actionError, setActionError] = useState("");
  const load = useCallback(async (signal: AbortSignal): Promise<Data> => {
    const [settings, history, schedule] = await Promise.all([
      aiManagementApi.settings(signal), aiManagementApi.settingHistory(signal),
      aiManagementApi.schedulePreview(signal),
    ]);
    return { settings, history, schedule };
  }, []);
  const query = useSessionRequest("ai-admin-settings", load, true);
  const byGroup = useMemo(() => {
    const map = new Map<string, AiSetting[]>();
    query.data?.settings.forEach(setting => map.set(setting.group, [...(map.get(setting.group) ?? []), setting]));
    return map;
  }, [query.data]);

  const requestUpdate = (setting: AiSetting) => {
    const value = drafts[setting.key] ?? setting.currentValue;
    const error = validate(setting, value);
    setErrors(previous => ({ ...previous, [setting.key]: error }));
    if (!error && value !== setting.currentValue) {
      setReason(""); setActionError(""); setPending({ kind: "update", setting, value });
    }
  };
  const confirm = async () => {
    if (!pending || !reason.trim()) return;
    setBusy(true); setActionError("");
    try {
      if (pending.kind === "update") await aiManagementApi.updateSetting(pending.setting.key, pending.value, reason, pending.setting.version);
      else if (pending.kind === "reset") await aiManagementApi.resetSetting(pending.setting.key, reason);
      else await aiManagementApi.setRuntimePause(pending.scope, pending.paused, reason);
      setPending(null); setReason(""); setDrafts({}); query.reload();
    } catch (error) {
      setActionError(error instanceof Error ? error.message : "Izmena nije sačuvana.");
    } finally { setBusy(false); }
  };
  const pauseCards = query.data ? [
    { scope: "TRAINING" as const, label: "Automatski trening", paused: query.data.schedule.trainingPaused, warning: "Ručni trening ostaje dostupan." },
    { scope: "SNAPSHOTS" as const, label: "Dnevni snapshot-i", paused: query.data.schedule.snapshotsPaused, warning: "Pauza može prekinuti buduću pokrivenost podataka." },
    { scope: "ALL" as const, label: "Ceo automatski AI rad", paused: query.data.schedule.automaticProcessingPaused, warning: "Heartbeat i ručne komande nastavljaju da rade." },
  ] : [];

  if (query.loading) return <p role="status">Učitavanje podešavanja...</p>;
  if (query.error) return <p role="alert" className="text-red-700">{query.error}</p>;
  if (!query.data) return null;
  return <div className="space-y-8">
    <section className="rounded-2xl border border-dust-grey bg-white p-5"><h2 className="text-xl font-bold text-yale-blue">Automatski rad</h2><p className="mt-1 text-sm text-graphite/65">Pauza ne prekida posao koji je već započet.</p><div className="mt-4 grid gap-4 lg:grid-cols-3">{pauseCards.map(item => <article key={item.scope} className={`rounded-xl border p-4 ${item.paused ? "border-amber-300 bg-amber-50" : "border-emerald-200 bg-emerald-50"}`}><div className="flex items-center justify-between gap-3"><h3 className="font-bold">{item.label}</h3><span className="text-sm font-semibold">{item.paused ? "PAUZIRANO" : "AKTIVNO"}</span></div><p className="mt-2 text-sm">{item.warning}</p><button type="button" onClick={() => { setReason(""); setActionError(""); setPending({ kind: "pause", scope: item.scope, paused: !item.paused, label: item.label }); }} className="mt-4 inline-flex items-center gap-2 rounded-lg bg-yale-blue px-4 py-2 font-semibold text-white">{item.paused ? <PlayCircle className="h-4 w-4" /> : <PauseCircle className="h-4 w-4" />}{item.paused ? "Nastavi" : "Pauziraj"}</button></article>)}</div><div className="mt-4 rounded-xl bg-slate-50 p-4 text-sm"><p>Vremenska zona: <strong>{query.data.schedule.timeZone}</strong></p><p>Sledeći snapshot: <strong>{date(query.data.schedule.nextSnapshotAt)}</strong></p><p>Sledeći trening: <strong>{date(query.data.schedule.nextTrainingAt)}</strong></p></div></section>
    {groups.map(group => <section key={group}><h2 className="text-xl font-bold text-yale-blue">{group}</h2><div className="mt-3 grid gap-4 xl:grid-cols-2">{(byGroup.get(group) ?? []).filter(setting => !setting.key.startsWith("runtime.pause.")).map(setting => { const value = drafts[setting.key] ?? setting.currentValue; return <article key={setting.key} className="rounded-2xl border border-dust-grey bg-white p-5"><div className="flex flex-wrap items-start justify-between gap-2"><div><h3 className="font-bold text-yale-blue">{setting.description}</h3><p className="mt-1 text-xs text-graphite/55">{setting.key}</p></div>{setting.overridden && <span className="rounded-full bg-blue-50 px-3 py-1 text-xs font-bold text-yale-blue">IZMENJENO</span>}</div><p className="mt-3 text-sm text-graphite/70">{setting.impact}</p><label className="mt-4 block text-sm font-semibold">Trenutna vrednost{setting.dataType === "BOOLEAN" ? <select value={value} onChange={event => setDrafts(previous => ({ ...previous, [setting.key]: event.target.value }))} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal"><option value="false">false</option><option value="true">true</option></select> : setting.dataType === "ENUM" ? <select value={value} onChange={event => setDrafts(previous => ({ ...previous, [setting.key]: event.target.value }))} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal">{setting.allowedValues.map(option => <option key={option}>{option}</option>)}</select> : <input value={value} onChange={event => setDrafts(previous => ({ ...previous, [setting.key]: event.target.value }))} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal" />}</label>{errors[setting.key] && <p role="alert" className="mt-2 text-sm text-red-700">{errors[setting.key]}</p>}<div className="mt-3 grid gap-1 text-xs text-graphite/65"><span>Podrazumevano: {setting.defaultValue}</span><span>Opseg: {setting.minimum ?? "—"} – {setting.maximum ?? "—"}</span><span>Poslednja izmena: {date(setting.updatedAt)}{setting.updatedByName ? ` · ${setting.updatedByName}` : ""}</span></div><div className="mt-4 flex flex-wrap gap-2"><button type="button" onClick={() => requestUpdate(setting)} className="inline-flex items-center gap-2 rounded-lg bg-yale-blue px-4 py-2 font-semibold text-white"><Save className="h-4 w-4" />Sačuvaj</button><button type="button" disabled={!setting.overridden} onClick={() => { setReason(""); setActionError(""); setPending({ kind: "reset", setting }); }} className="inline-flex items-center gap-2 rounded-lg border border-dust-grey px-4 py-2 font-semibold disabled:opacity-40"><RotateCcw className="h-4 w-4" />Vrati podrazumevano</button></div></article>; })}</div></section>)}
    <section><h2 className="text-xl font-bold text-yale-blue">Istorija izmena</h2><div className="mt-3 space-y-2">{query.data.history.length === 0 ? <p>Nema sačuvanih izmena.</p> : query.data.history.map(item => <article key={item.id} className="rounded-xl border border-dust-grey bg-white p-4 text-sm"><div className="flex flex-wrap justify-between gap-2"><strong>{item.key} · {item.action}</strong><span>{date(item.changedAt)}</span></div><p className="mt-1">{item.oldValue} → {item.newValue}</p><p className="text-graphite/65">{item.reason}{item.actorName ? ` · ${item.actorName}` : ""}</p></article>)}</div></section>
    {pending && <AiCommandConfirmation title={pending.kind === "pause" ? `${pending.paused ? "Pauzirati" : "Nastaviti"}: ${pending.label}?` : pending.kind === "reset" ? "Vratiti podrazumevanu vrednost?" : "Sačuvati novo AI podešavanje?"} description={pending.kind === "pause" ? "Promena važi za nova automatska izvršavanja i ne prekida posao koji već radi." : "Izmena će važiti tek za nove poslove i nove modele. Istorijski modeli ostaju nepromenjeni."} reason={reason} requireReason busy={busy} error={actionError} onReasonChange={setReason} onConfirm={() => void confirm()} onCancel={() => !busy && setPending(null)} />}
  </div>;
}
