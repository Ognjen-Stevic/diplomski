import { useId } from "react";
import { riskLabels } from "../../../features/ai/constants/risk_labels";
import type { AssessmentStatus, Level, ModelProvenance, StaleReason } from "../../../features/ai/types/risk_types";
import { provenanceLabels, staleReasonLabels } from "./risk_metadata_labels";

type RiskBadgeProps = {
  level: Level;
  status?: AssessmentStatus | null;
  modelVersion?: string | null;
  modelProvenance?: ModelProvenance | null;
  assessedAt?: string | null;
  staleReasons?: StaleReason[];
  tooltipFocusable?: boolean;
};

export function RiskBadge({
  level,
  status,
  modelVersion,
  modelProvenance,
  assessedAt,
  staleReasons = [],
  tooltipFocusable = true,
}: RiskBadgeProps) {
  const tooltipId = useId();
  const colors =
    level === "HIGH"
      ? "bg-red-50 text-red-700"
      : level === "MEDIUM"
        ? "bg-amber-50 text-amber-800"
        : level === "LOW"
          ? "bg-green-50 text-green-800"
          : "bg-dust-grey/40 text-graphite";
  const metadata = [
    `Model procene: ${modelVersion ?? "Podatak nije dostupan"}`,
    `Vreme procene: ${assessedAt ? new Date(assessedAt).toLocaleString("sr-Latn-RS") : "Podatak nije dostupan"}`,
    `Poreklo modela: ${modelProvenance ? provenanceLabels[modelProvenance] : "Podatak nije dostupan"}`,
    ...staleReasons.map((reason) => staleReasonLabels[reason]),
  ];
  if (modelProvenance === "SYNTHETIC_DEMO")
    metadata.push("Upozorenje: procena je napravljena demonstracionim modelom.");
  if (modelProvenance === "UNVERIFIED")
    metadata.push("Upozorenje: poreklo modela nije potvrđeno.");

  return (
    <span className="group relative inline-flex">
      <span
        className={`inline-block rounded-full px-3 py-1 text-xs font-bold ${colors}`}
        aria-label={`${status === "MODEL_UNAVAILABLE" ? "AI model nije dostupan" : riskLabels[level]}. ${metadata.join(". ")}`}
        aria-describedby={tooltipId}
        tabIndex={tooltipFocusable ? 0 : undefined}
      >
        {status === "MODEL_UNAVAILABLE" ? "AI model nije dostupan" : riskLabels[level]}
      </span>
      <span
        id={tooltipId}
        role="tooltip"
        className="pointer-events-none invisible absolute bottom-full left-0 z-30 mb-2 w-72 rounded-lg bg-graphite px-3 py-2 text-left text-xs font-normal leading-5 text-white opacity-0 shadow-lg transition group-hover:visible group-hover:opacity-100 group-focus-within:visible group-focus-within:opacity-100"
      >
        {metadata.map((line) => <span key={line} className="block">{line}</span>)}
      </span>
    </span>
  );
}
