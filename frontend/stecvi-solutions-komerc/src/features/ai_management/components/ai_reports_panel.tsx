import { useCallback, useMemo, useState } from "react";
import { Download } from "lucide-react";
import { useSessionRequest } from "../../../shared/hooks/use_session_request";
import { aiManagementApi } from "../apis/ai_management_api";

type Period = "WEEK" | "MONTH" | "CUSTOM";

const pad = (value: number) => String(value).padStart(2, "0");
const dateInput = (value: Date) => `${value.getFullYear()}-${pad(value.getMonth() + 1)}-${pad(value.getDate())}`;
const monthInput = (value: Date) => `${value.getFullYear()}-${pad(value.getMonth() + 1)}`;
const atStart = (value: string) => {
  const [year, month, day] = value.split("-").map(Number);
  return new Date(year, month - 1, day);
};
const addDays = (value: Date, days: number) => new Date(value.getFullYear(), value.getMonth(), value.getDate() + days);
const displayDate = (value: string | null) => value ? new Date(value).toLocaleString("sr-Latn-RS") : "—";

function periodQuery(period: Period, month: string, customFrom: string, customTo: string) {
  const today = new Date();
  let from: Date;
  let to: Date;
  if (period === "MONTH") {
    const [year, selectedMonth] = month.split("-").map(Number);
    from = new Date(year, selectedMonth - 1, 1);
    to = new Date(year, selectedMonth, 1);
  } else if (period === "CUSTOM") {
    from = atStart(customFrom);
    to = addDays(atStart(customTo), 1);
  } else {
    to = addDays(today, 1);
    from = addDays(today, -6);
  }
  return new URLSearchParams({ from: from.toISOString(), to: to.toISOString() }).toString();
}

export function AiReportsPanel() {
  const today = useMemo(() => new Date(), []);
  const [period, setPeriod] = useState<Period>("WEEK");
  const [month, setMonth] = useState(monthInput(today));
  const [customFrom, setCustomFrom] = useState(dateInput(addDays(today, -6)));
  const [customTo, setCustomTo] = useState(dateInput(today));
  const [downloadError, setDownloadError] = useState("");
  const [downloading, setDownloading] = useState<string | null>(null);
  const valid = period !== "CUSTOM" || customFrom <= customTo;
  const queryString = useMemo(
    () => valid ? periodQuery(period, month, customFrom, customTo) : "",
    [period, month, customFrom, customTo, valid],
  );
  const load = useCallback(
    (signal: AbortSignal) => aiManagementApi.report(queryString, signal),
    [queryString],
  );
  const query = useSessionRequest(`ai-admin-report:${queryString}`, load, valid);

  const download = async (format: "csv" | "pdf") => {
    setDownloading(format); setDownloadError("");
    try { await aiManagementApi.downloadReport(queryString, format); }
    catch (error) { setDownloadError(error instanceof Error ? error.message : "Izveštaj nije preuzet."); }
    finally { setDownloading(null); }
  };

  const counts = query.data?.counts;
  return <div className="space-y-8">
    <section className="rounded-2xl border border-dust-grey bg-white p-5">
      <h2 className="text-xl font-bold text-yale-blue">Period izveštaja</h2>
      <div className="mt-4 flex flex-wrap gap-2">
        {([ ["WEEK", "Poslednjih 7 dana"], ["MONTH", "Mesečni"], ["CUSTOM", "Prilagođeni"] ] as const).map(([value, label]) =>
          <button key={value} type="button" onClick={() => setPeriod(value)} className={`rounded-lg px-4 py-2 font-semibold ${period === value ? "bg-yale-blue text-white" : "border border-dust-grey"}`}>{label}</button>)}
      </div>
      {period === "MONTH" && <label className="mt-4 block max-w-xs text-sm font-semibold">Mesec<input aria-label="Mesec izveštaja" type="month" value={month} onChange={event => setMonth(event.target.value)} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal" /></label>}
      {period === "CUSTOM" && <div className="mt-4 grid max-w-xl gap-3 sm:grid-cols-2"><label className="text-sm font-semibold">Od<input aria-label="Početni datum izveštaja" type="date" value={customFrom} onChange={event => setCustomFrom(event.target.value)} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal" /></label><label className="text-sm font-semibold">Do<input aria-label="Krajnji datum izveštaja" type="date" value={customTo} onChange={event => setCustomTo(event.target.value)} className="mt-1 w-full rounded-lg border border-dust-grey p-2 font-normal" /></label></div>}
      {!valid && <p role="alert" className="mt-2 text-sm text-red-700">Početni datum mora biti pre krajnjeg datuma.</p>}
      <div className="mt-4 flex flex-wrap gap-2"><button type="button" disabled={!valid || downloading !== null} onClick={() => void download("csv")} className="inline-flex items-center gap-2 rounded-lg bg-yale-blue px-4 py-2 font-semibold text-white disabled:opacity-50"><Download className="h-4 w-4" />{downloading === "csv" ? "Preuzimanje..." : "Preuzmi CSV"}</button><button type="button" disabled={!valid || downloading !== null} onClick={() => void download("pdf")} className="inline-flex items-center gap-2 rounded-lg border border-yale-blue px-4 py-2 font-semibold text-yale-blue disabled:opacity-50"><Download className="h-4 w-4" />{downloading === "pdf" ? "Preuzimanje..." : "Preuzmi PDF"}</button></div>
      {downloadError && <p role="alert" className="mt-2 text-sm text-red-700">{downloadError}</p>}
    </section>

    {query.loading && <p role="status">Učitavanje operativnog izveštaja...</p>}
    {query.error && <p role="alert" className="rounded-xl bg-red-50 p-4 text-red-800">{query.error}</p>}
    {query.data && <>
      <section><h2 className="text-xl font-bold text-yale-blue">Operativna statistika</h2><p className="mt-1 text-sm text-graphite/65">{query.data.intervalSemantics}</p><div className="mt-4 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[
        ["Obrađena trebovanja", counts?.processedRequisitions], ["Generisane procene", counts?.generatedAssessments],
        ["Operativne greške", counts?.operationalErrors], ["Ponovni pokušaji", counts?.retryAttempts],
        ["Pokušaji treninga", counts?.trainingAttempts], ["Promovisani modeli", counts?.promotedModels],
        ["Odbijeni modeli", counts?.rejectedModels], ["Zadržan aktivni model", counts?.keptActiveModels],
      ].map(([label, value]) => <article key={label} className="rounded-xl border border-dust-grey bg-white p-4"><p className="text-sm text-graphite/65">{label}</p><p className="mt-1 text-2xl font-bold text-yale-blue">{value}</p></article>)}</div></section>

      <section><h2 className="text-xl font-bold text-yale-blue">Odluke treninga</h2><div className="mt-3 overflow-x-auto rounded-xl border border-dust-grey bg-white"><table className="w-full min-w-[760px] text-left text-sm"><thead className="bg-slate-50"><tr><th className="p-3">Vreme</th><th className="p-3">Status</th><th className="p-3">Model</th><th className="p-3">Odluka</th><th className="p-3">Ishod</th></tr></thead><tbody>{query.data.trainingDecisions.map(item => <tr key={item.jobId} className="border-t border-dust-grey"><td className="p-3">{displayDate(item.startedAt)}</td><td className="p-3">{item.status}</td><td className="p-3">{item.modelVersion ?? "Nije napravljen"}</td><td className="p-3">{item.promotionDecision ?? "Nije dostupna"}</td><td className="p-3">{item.outcome ?? item.promotionReason ?? "—"}</td></tr>)}</tbody></table></div>{query.data.trainingDecisions.length === 0 && <p className="mt-3">Nema pokušaja treninga u izabranom periodu.</p>}</section>

      <section><h2 className="text-xl font-bold text-yale-blue">Trend rizika po modelu</h2><p className="mt-1 text-sm text-graphite/65">Rezultati različitih modela prikazani su u odvojenim redovima. Bez predikcije se ne računa kao LOW, MEDIUM ili HIGH.</p><div className="mt-3 overflow-x-auto rounded-xl border border-dust-grey bg-white"><table className="w-full min-w-[760px] text-left text-sm"><thead className="bg-slate-50"><tr><th className="p-3">Datum</th><th className="p-3">Model</th><th className="p-3">Poreklo</th><th className="p-3">LOW</th><th className="p-3">MEDIUM</th><th className="p-3">HIGH</th><th className="p-3">Bez predikcije / nedovoljno</th></tr></thead><tbody>{query.data.riskTrend.map((item, index) => <tr key={`${item.date}-${item.modelId ?? "none"}-${index}`} className="border-t border-dust-grey"><td className="p-3">{item.date}</td><td className="p-3 font-semibold">{item.modelVersion}</td><td className="p-3">{item.provenance ?? "Nije dostupno"}</td><td className="p-3">{item.low}</td><td className="p-3">{item.medium}</td><td className="p-3">{item.high}</td><td className="p-3">{item.unavailableOrInsufficient}</td></tr>)}</tbody></table></div>{query.data.riskTrend.length === 0 && <p className="mt-3">Nema istorijskih procena u izabranom periodu.</p>}</section>

      <section><h2 className="text-xl font-bold text-yale-blue">Kupci koji su prešli u HIGH</h2><div className="mt-3 space-y-3">{query.data.highRiskTransitions.map(item => <article key={`${item.customerId}-${item.assessedAt}`} className="rounded-xl border border-dust-grey bg-white p-4"><div className="flex flex-wrap justify-between gap-2"><h3 className="font-bold text-yale-blue">{item.customerName}</h3><span>{displayDate(item.assessedAt)}</span></div><p className="mt-1 text-sm">Prethodno: {item.previousLevel ?? "Nema prethodne procene"} · Model {item.modelVersion}</p><p className={`mt-2 text-sm font-semibold ${item.contactRecorded ? "text-green-700" : "text-amber-800"}`}>{item.contactRecorded ? "Kontakt je evidentiran" : "Kontakt nije evidentiran"}{item.latestActivityType ? ` · Poslednja aktivnost: ${item.latestActivityType}` : ""}</p></article>)}</div>{query.data.highRiskTransitions.length === 0 && <p className="mt-3">Nema novih prelazaka u HIGH u izabranom periodu.</p>}</section>

      <section className="rounded-xl bg-amber-50 p-4 text-sm text-amber-950"><h2 className="font-bold">Ograničenja istorijskih podataka</h2><ul className="mt-2 list-disc space-y-1 pl-5">{query.data.historicalLimitations.map(item => <li key={item}>{item}</li>)}</ul></section>
    </>}
  </div>;
}
