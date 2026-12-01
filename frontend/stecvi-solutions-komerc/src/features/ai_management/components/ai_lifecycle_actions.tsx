import { useState } from "react";
import { aiManagementApi } from "../apis/ai_management_api";
import type { EligibilityPreview } from "../types/ai_management_types";
import { useCommandJobs } from "../hooks/use_command_jobs";
import { AiCommandConfirmation } from "./ai_command_confirmation";
import { AiCommandJobs } from "./ai_command_jobs";

type Action = "training" | "eligibility" | "refresh" | "retry" | "rollback";
const descriptions: Record<Action, { title: string; description: string; needsReason: boolean }> = {
  training: { title: "Pokrenuti trening sada?", description: "Biće primenjeni postojeći uslovi, lease, fingerprint i pravila promocije. Trening neće potrošiti nedeljni termin.", needsReason: false },
  eligibility: { title: "Proveriti uslove?", description: "Provera je samo za čitanje: neće trenirati ili aktivirati model niti menjati skupove podataka.", needsReason: false },
  refresh: { title: "Osvežiti sve procene?", description: "Procene će biti ponovo izračunate bez pravljenja novih snapshot zapisa.", needsReason: false },
  retry: { title: "Ponoviti neuspele obrade?", description: "Samo FAILED stavke iz izabranog reda biće vraćene na PENDING. Uspešne i aktivne stavke se ne menjaju.", needsReason: true },
  rollback: { title: "Vratiti prethodni model?", description: "Prethodni podoban i kompatibilan model biće aktiviran, a procene zatim osvežene.", needsReason: true },
};

export function AiLifecycleActions() {
  const [action, setAction] = useState<Action | null>(null);
  const [reason, setReason] = useState("");
  const [scope, setScope] = useState<"OUTBOX" | "ASSESSMENT" | "ALL">("ALL");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [preview, setPreview] = useState<EligibilityPreview | null>(null);
  const commandJobs = useCommandJobs();

  const open = (value: Action) => { setAction(value); setReason(""); setError(""); };
  const confirm = async () => {
    if (!action || busy) return;
    setBusy(true); setError("");
    try {
      if (action === "eligibility") {
        setPreview(await aiManagementApi.previewEligibility());
      } else {
        const key = crypto.randomUUID();
        const accepted = action === "training" ? await aiManagementApi.startTraining(key)
          : action === "refresh" ? await aiManagementApi.refreshAssessments(key)
            : action === "rollback" ? await aiManagementApi.rollbackModel(reason.trim(), key)
              : await aiManagementApi.retryQueues(scope, reason.trim(), key);
        commandJobs.addJob(accepted.jobId);
      }
      setAction(null);
    } catch (requestError) {
      setError(requestError instanceof Error ? requestError.message : "Komanda nije poslata.");
    } finally { setBusy(false); }
  };

  return <div className="space-y-6">
    <section className="rounded-2xl border border-dust-grey bg-white p-5"><h2 className="text-lg font-bold text-yale-blue">Kontrolisane AI akcije</h2><p className="mt-1 text-sm text-graphite/65">Svaka promena zahteva potvrdu, čuva izvršioca i ostavlja trajni audit zapis.</p><div className="mt-4 flex flex-wrap gap-3"><button onClick={() => open("training")} className="rounded-xl bg-yale-blue px-4 py-2.5 font-semibold text-white">Pokreni trening sada</button><button onClick={() => open("eligibility")} className="rounded-xl border border-yale-blue px-4 py-2.5 font-semibold text-yale-blue">Samo proveri uslove</button><button onClick={() => open("refresh")} className="rounded-xl border border-yale-blue px-4 py-2.5 font-semibold text-yale-blue">Osveži procene</button><button onClick={() => open("rollback")} className="rounded-xl border border-amber-500 px-4 py-2.5 font-semibold text-amber-800">Vrati prethodni model</button><label className="flex items-center gap-2 rounded-xl border border-dust-grey px-3 text-sm">Red<select value={scope} onChange={event => setScope(event.target.value as typeof scope)} className="bg-transparent py-2.5"><option value="ALL">Svi</option><option value="OUTBOX">Trebovanja</option><option value="ASSESSMENT">Procene</option></select></label><button onClick={() => open("retry")} className="rounded-xl border border-red-300 px-4 py-2.5 font-semibold text-red-800">Ponovi neuspele obrade</button></div></section>
    {preview && <section className={`rounded-2xl p-5 ${preview.eligible ? "bg-green-50 text-green-950" : "bg-amber-50 text-amber-950"}`}><h2 className="font-bold">{preview.eligible ? "Trening je trenutno moguć" : "Trening trenutno nije moguć"}</h2><p className="mt-2 text-sm">{preview.explanation}</p><p className="mt-2 text-sm">Ukupno: {preview.availableExamples}/{preview.requiredExamples} · trening: {preview.trainingExamples} · evaluacija: {preview.evaluationExamples}</p><div className="mt-3 overflow-x-auto"><table className="w-full min-w-[520px] text-left text-sm"><thead><tr><th className="p-2">Klasa</th><th className="p-2">Ukupno</th><th className="p-2">Trening</th><th className="p-2">Evaluacija</th></tr></thead><tbody>{preview.totalClasses.map((item, index) => <tr key={item.riskClass} className="border-t border-current/15"><th className="p-2">{item.riskClass}</th><td className="p-2">{item.available}/{item.required}</td><td className="p-2">{preview.trainingClasses[index]?.available}/{preview.trainingClasses[index]?.required}</td><td className="p-2">{preview.evaluationClasses[index]?.available}/{preview.evaluationClasses[index]?.required}</td></tr>)}</tbody></table></div>{preview.blockers.length > 0 && <ul className="mt-3 list-disc space-y-1 pl-5 text-sm">{preview.blockers.map(item => <li key={item}>{item}</li>)}</ul>}</section>}
    <AiCommandJobs jobs={commandJobs.jobs} error={commandJobs.error} />
    {action && <AiCommandConfirmation title={descriptions[action].title} description={descriptions[action].description} requireReason={descriptions[action].needsReason} reason={reason} busy={busy} error={error} onReasonChange={setReason} onConfirm={() => void confirm()} onCancel={() => { if (!busy) setAction(null); }} />}
  </div>;
}
