export type QueueStatus = { pending: number; processing: number; failed: number; oldestPending: string | null };
export type Capacity = { current: number; limit: number; percentage: number; warning: boolean };
export type AiIssue = { id: number; area: string; error: string; occurredAt: string; lastSeenAt: string; occurrenceCount: number; acknowledgedAt: string | null; acknowledgedBy: number | null; resolvedAt: string | null };
export type AiStatus = {
  operationalStatus: "RUNNING" | "DEGRADED" | "STARTING";
  schedulerHeartbeatAt: string | null;
  heartbeatStale: boolean;
  operationalExplanation: string;
  activeModel: null | { id: string; version: string; provenance: string; activatedAt: string | null; macroF1: number | null; recall: Record<string, number> };
  lastCaptureAt: string | null;
  lastSnapshotAt: string | null;
  lastAssessmentRefreshAt: string | null;
  lastEligibilityCheckAt: string | null;
  lastTrainingAttemptAt: string | null;
  lastTrainingOutcome: string | null;
  lastPromotionDecision: string | null;
  lastPromotionReason: string | null;
  outbox: QueueStatus;
  assessments: QueueStatus;
  readiness: { eligibleSamples: number; newMatureSamples: number; trainingSamples: number | null; evaluationSamples: number | null; classDistribution: number[]; trainingClassDistribution: number[] | null; evaluationClassDistribution: number[] | null; missingPrerequisites: string[]; explanation: string };
  issues: AiIssue[];
  nextSnapshotAt: string | null;
  nextTrainingAt: string | null;
  snapshots: Capacity;
  observations: Capacity;
};
export type AiJob = { id: string | null; type: string; status: string; startedAt: string; completedAt: string | null; durationMs: number | null; outcome: string | null; error: string | null; details: unknown; scheduleKey: string | null; grouped: boolean; executionCount: number; successfulCount: number; unsuccessfulCount: number; triggerType: string | null; actorId: number | null; parentJobId: string | null; progressCurrent: number; progressTotal: number | null; heartbeatAt: string | null };
export type Page<T> = { content: T[]; totalElements: number; totalPages: number; pageNumber: number; pageSize: number };
export type AuditEvent = { id: number; occurredAt: string; eventType: string; severity: string; actorId: number | null; correlationId: string | null; jobId: string | null; modelId: string | null; modelVersion: string | null; customerId: number | null; status: string | null; durationMs: number | null; details: unknown };
export type AuditPage = Page<AuditEvent> & { historicalCoverage: string };

export type AiModelSummary = {
  id: string; version: string; trainedAt: string; provenance: string; active: boolean;
  eligible: boolean; promotionDecision: string | null; promotionReason: string | null;
  comparedModelId: string | null; comparedModelVersion: string | null; datasetFingerprint: string | null;
};
export type MetricSet = {
  count: number; confusion: number[][]; precision: number[]; recall: number[];
  f1: number[]; macroF1: number; distribution: number[];
};
export type EvaluationMetrics = {
  trainingCount: number; model: MetricSet; baseline: MetricSet; eligible: boolean;
  reason: string; trainOutcomeEnd: string; evaluationStart: string; observedThrough: string; algorithm: string;
};
export type TrainingDataset = {
  fingerprint: string; status: string; matureCount: number; trainingCount: number; evaluationCount: number;
  classDistribution: number[]; trainingClassDistribution: number[] | null; evaluationClassDistribution: number[] | null;
  firstSnapshotAt: string | null; lastSnapshotAt: string | null; createdAt: string; completedAt: string | null;
  attempts: number; decisionReason: string | null; modelId: string | null; modelVersion: string | null;
  featureSchemaVersion: number | null; featureNames: string[] | null; outcomeSemantics: string | null;
  evaluationManifestComplete: boolean;
};
export type DecisionTreeNode = {
  id: number; depth: number; type: "SPLIT" | "LEAF"; feature: string | null; threshold: number | null;
  trueChildId: number | null; falseChildId: number | null; trueCondition: string | null; falseCondition: string | null;
  prediction: number | null; predictionLabel: string | null;
};
export type DecisionTreeProjection = { rootId: number; nodeCount: number; maxDepth: number; nodes: DecisionTreeNode[] };
export type AiModelDetail = {
  model: AiModelSummary; evaluation: EvaluationMetrics | null; incumbentMetrics: MetricSet | null;
  configuration: Record<string, unknown> | null; dataset: TrainingDataset | null;
  tree: DecisionTreeProjection | null; treeUnavailableReason: string | null; unavailableInformation: string[];
};
export type ModelActivation = {
  id: number; modelId: string; modelVersion: string; activatedAt: string; deactivatedAt: string | null;
  previousModelId: string | null; previousModelVersion: string | null; replacementModelId: string | null;
  replacementModelVersion: string | null; reason: string; actionType: string | null;
  actorId: number | null; actorName: string | null;
};
export type ModelComparison = {
  datasetFingerprint: string; evaluationExamples: number; featureSchemaVersion: number | null;
  outcomeSemantics: string | null; leftModel: AiModelSummary; leftMetrics: MetricSet;
  rightModel: AiModelSummary; rightMetrics: MetricSet;
};
export type CommandAccepted = { jobId: string; status: string; reused: boolean };
export type ClassReadiness = { riskClass: string; available: number; required: number; deficit: number };
export type EligibilityPreview = {
  eligible: boolean; requiredExamples: number; availableExamples: number;
  trainingExamples: number; evaluationExamples: number;
  totalClasses: ClassReadiness[]; trainingClasses: ClassReadiness[];
  evaluationClasses: ClassReadiness[]; blockers: string[]; explanation: string;
};

export type AiSetting = {
  key: string; group: string; currentValue: string; defaultValue: string; dataType: string;
  minimum: string | null; maximum: string | null; allowedValues: string[];
  description: string; impact: string; updatedAt: string | null; updatedBy: number | null;
  updatedByName: string | null; version: number; overridden: boolean;
};
export type AiSettingHistory = {
  id: number; key: string; oldValue: string; newValue: string; action: string;
  reason: string; changedAt: string; actorId: number | null; actorName: string | null;
};
export type AiSchedulePreview = {
  timeZone: string; nextSnapshotAt: string | null; nextTrainingAt: string | null;
  automaticProcessingPaused: boolean; snapshotsPaused: boolean; trainingPaused: boolean;
};

export type AiOperationalReport = {
  from: string; to: string; generatedAt: string; intervalSemantics: string;
  counts: {
    processedRequisitions: number; generatedAssessments: number; operationalErrors: number;
    retryAttempts: number; trainingAttempts: number; promotedModels: number;
    rejectedModels: number; keptActiveModels: number;
  };
  trainingDecisions: Array<{
    jobId: string; startedAt: string; completedAt: string | null; status: string;
    outcome: string | null; datasetFingerprint: string | null; modelId: string | null;
    modelVersion: string | null; promotionDecision: string | null; promotionReason: string | null;
  }>;
  riskTrend: Array<{
    date: string; modelId: string | null; modelVersion: string; provenance: string | null;
    low: number; medium: number; high: number; unavailableOrInsufficient: number;
  }>;
  highRiskTransitions: Array<{
    customerId: number; customerName: string; assessedAt: string; previousLevel: string | null;
    modelId: string | null; modelVersion: string; provenance: string | null;
    contactRecorded: boolean; latestActivityType: string | null; latestActivityAt: string | null;
  }>;
  historicalLimitations: string[];
};
