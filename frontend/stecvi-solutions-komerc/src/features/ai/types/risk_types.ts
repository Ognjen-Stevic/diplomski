export type Level = "LOW" | "MEDIUM" | "HIGH" | "INSUFFICIENT_DATA";

export type ModelProvenance = "PRODUCTION" | "SYNTHETIC_DEMO" | "UNVERIFIED";

export type StaleReason =
  | "OLDER_THAN_TWO_DAYS"
  | "PREVIOUS_MODEL"
  | "MISSING_ASSESSMENT"
  | "ASSESSMENT_UNAVAILABLE";

export type AssessmentMetadata = {
  modelId: string | null;
  modelVersion: string | null;
  modelProvenance: ModelProvenance | null;
  assessedAt: string | null;
};

export type AssessmentStatus = "ASSESSED" | "INSUFFICIENT_DATA" | "MODEL_UNAVAILABLE";

export type Assessment = {
  level: Level;
  at: string | null;
  status: AssessmentStatus;
  factors: string[];
  recommendation: string;
  stale: boolean;
  staleReasons: StaleReason[];
  features: Record<string, number> | null;
} & AssessmentMetadata;

export type RiskListItem = {
  customerId: number;
  customerName: string;
  level: Level;
  status: AssessmentStatus | null;
  at: string | null;
  recommendation: string;
  stale: boolean;
  staleReasons: StaleReason[];
} & AssessmentMetadata;

export type RiskBatchItem = {
  customerId: number;
  level: Level;
  status: AssessmentStatus | null;
  stale: boolean;
  staleReasons: StaleReason[];
} & AssessmentMetadata;

export type RiskPage = { content: RiskListItem[]; total: number; page: number; size: number };

export type RiskHistoryItem = {
  at: string;
  assessedAt: string;
  level: Level;
  modelId: string | null;
  modelVersion: string | null;
  modelProvenance: ModelProvenance | null;
  modelChanged: boolean;
};

export type RiskHistoryPage = {
  content: RiskHistoryItem[];
  total: number;
  page: number;
  size: number;
};

export type Summary = {
  total: number;
  distribution: Partial<Record<Level | "MODEL_UNAVAILABLE", number>>;
  increased: number;
  highRiskPercentage: number | null;
  teams: {
    manager_id: number | null;
    manager_name: string;
    customers: number;
    high: number;
  }[];
};

export type Activity = {
  id: number;
  type: string;
  at: string;
  outcome: string;
};

export type ActivityInput = { type: string; notes: string; outcome: string };
