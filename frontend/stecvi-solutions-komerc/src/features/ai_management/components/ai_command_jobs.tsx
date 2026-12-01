import type { AiJob } from "../types/ai_management_types";

const date = (value: string | null) => value ? new Date(value).toLocaleString("sr-Latn-RS") : "Nije dostupno";

export function AiCommandJobs({ jobs, error }: { jobs: AiJob[]; error: string }) {
  if (jobs.length === 0 && !error) return null;
  return <section className="rounded-2xl border border-dust-grey bg-white p-5">
    <h2 className="text-lg font-bold text-yale-blue">Nedavne administrativne komande</h2>
    <p className="mt-1 text-sm text-graphite/65">Status se čita iz PostgreSQL-a i ostaje dostupan posle navigacije ili ponovnog pokretanja.</p>
    {error && <p role="alert" className="mt-3 text-red-700">{error}</p>}
    <div className="mt-4 space-y-3">{jobs.map(job => {
      const percentage = job.progressTotal && job.progressTotal > 0 ? Math.min(100, 100 * job.progressCurrent / job.progressTotal) : null;
      return <article key={job.id} className="rounded-xl border border-dust-grey p-4"><div className="flex flex-wrap items-center justify-between gap-2"><h3 className="font-bold text-yale-blue">{job.type}</h3><span className="rounded-full bg-slate-100 px-3 py-1 text-xs font-bold">{job.status}</span></div><p className="mt-2 text-sm">{job.outcome ?? "Komanda čeka ili je u toku."}</p>{job.error && <p className="mt-2 text-sm text-red-700">{job.error}</p>}{percentage !== null && <div className="mt-3"><div className="h-2 overflow-hidden rounded-full bg-slate-100"><div className="h-full bg-stormy-teal" style={{ width: `${percentage}%` }} /></div><p className="mt-1 text-xs">{job.progressCurrent} / {job.progressTotal} ({percentage.toFixed(0)}%)</p></div>}<p className="mt-2 text-xs text-graphite/55">Poslato: {date(job.startedAt)} · ID: {job.id}</p></article>;
    })}</div>
  </section>;
}
