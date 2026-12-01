import { useCallback, useState } from "react";
import { riskApi } from "../../../features/ai/apis/risk_api";
import { useSessionRequest } from "../../hooks/use_session_request";
import { Pagination } from "../pagination";
import { RiskBadge } from "./risk_badge";
import { provenanceLabels } from "./risk_metadata_labels";

export function CustomerAiHistory({ customerId }: { customerId: number }) {
  const [page, setPage] = useState(0);
  const load = useCallback(
    (signal: AbortSignal) => riskApi.history(customerId, page, signal),
    [customerId, page],
  );
  const query = useSessionRequest(`customer-ai-history:${customerId}:${page}`, load, true);
  const totalPages = query.data ? Math.ceil(query.data.total / query.data.size) : 0;

  return (
    <section className="mt-6 border-t border-dust-grey pt-5" aria-labelledby="ai-history-title">
      <h4 id="ai-history-title" className="font-bold text-yale-blue">Istorija AI procena</h4>
      {query.loading && <p role="status" className="mt-3">Učitavanje istorije procena...</p>}
      {query.error && (
        <p role="alert" className="mt-3 rounded-lg bg-red-50 px-3 py-2 text-red-700">
          Istorija procena trenutno nije dostupna.{" "}
          <button type="button" className="font-semibold underline" onClick={query.reload}>
            Pokušaj ponovo
          </button>
        </p>
      )}
      {query.data && query.data.content.length === 0 && query.data.total === 0 && (
        <p className="mt-3 text-graphite/65">Nema sačuvanih AI procena za ovog kupca.</p>
      )}
      {query.data && query.data.content.length === 0 && query.data.total > 0 && (
        <p className="mt-3 text-graphite/65">Na ovoj stranici nema AI procena.</p>
      )}
      {query.data && query.data.content.length > 0 && (
        <>
          <ol className="mt-3 space-y-3">
            {query.data.content.map((item) => (
              <li key={`${item.at}-${item.modelId ?? "legacy"}`} className="rounded-xl border border-dust-grey bg-slate-50/60 p-3">
                {item.modelChanged && (
                  <p className="mb-2 text-xs font-bold uppercase tracking-wide text-stormy-teal">
                    Promena modela
                  </p>
                )}
                <RiskBadge
                  level={item.level}
                  modelVersion={item.modelVersion}
                  modelProvenance={item.modelProvenance}
                  assessedAt={item.assessedAt}
                />
                <dl className="mt-2 grid gap-1 text-sm sm:grid-cols-2">
                  <div><dt className="inline text-graphite/60">Vreme procene: </dt><dd className="inline font-semibold">{new Date(item.assessedAt).toLocaleString("sr-Latn-RS")}</dd></div>
                  <div><dt className="inline text-graphite/60">Model procene: </dt><dd className="inline font-semibold">{item.modelVersion ?? "Podatak nije dostupan"}</dd></div>
                  <div><dt className="inline text-graphite/60">Poreklo modela: </dt><dd className="inline font-semibold">{item.modelProvenance ? provenanceLabels[item.modelProvenance] : "Podatak nije dostupan"}</dd></div>
                </dl>
                {item.modelProvenance === "SYNTHETIC_DEMO" && <p role="note" className="mt-2 text-sm font-semibold text-amber-800">Procena je napravljena demonstracionim modelom.</p>}
                {item.modelProvenance === "UNVERIFIED" && <p role="note" className="mt-2 text-sm font-semibold text-amber-800">Poreklo modela ove procene nije potvrđeno.</p>}
              </li>
            ))}
          </ol>
        </>
      )}
      {query.data && <Pagination currentPage={page + 1} totalPages={totalPages} onChange={(next) => setPage(next - 1)} />}
    </section>
  );
}
