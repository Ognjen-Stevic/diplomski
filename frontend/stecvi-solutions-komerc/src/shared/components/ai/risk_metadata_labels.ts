import type { ModelProvenance, StaleReason } from "../../../features/ai/types/risk_types";

export const provenanceLabels: Record<ModelProvenance, string> = {
  PRODUCTION: "Produkcioni model",
  SYNTHETIC_DEMO: "Demonstracioni model",
  UNVERIFIED: "Nepotvrđen model",
};

export const staleReasonLabels: Record<StaleReason, string> = {
  OLDER_THAN_TWO_DAYS: "Procena je starija od dva dana",
  PREVIOUS_MODEL: "Procena je izvršena prethodnom verzijom modela",
  MISSING_ASSESSMENT: "Procena još nije izvršena",
  ASSESSMENT_UNAVAILABLE: "Procena trenutno nije dostupna",
};
