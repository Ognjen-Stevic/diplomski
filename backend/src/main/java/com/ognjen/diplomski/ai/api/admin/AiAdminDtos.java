package com.ognjen.diplomski.ai.api.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AiAdminDtos {
  private AiAdminDtos() {}

  public record Page<T>(List<T> content, long totalElements, int totalPages, int pageNumber, int pageSize) {}
  public record QueueStatus(long pending, long processing, long failed, Instant oldestPending) {}
  public record ActiveModel(UUID id, String version, String provenance, Instant activatedAt, Double macroF1, Map<String, Double> recall) {}
  public record Readiness(int eligibleSamples, int newMatureSamples, Integer trainingSamples, Integer evaluationSamples, List<Integer> classDistribution, List<Integer> trainingClassDistribution, List<Integer> evaluationClassDistribution, List<String> missingPrerequisites, String explanation) {}
  public record Capacity(long current, long limit, double percentage, boolean warning) {}
  public record Issue(long id, String area, String error, Instant occurredAt, Instant lastSeenAt, int occurrenceCount, Instant acknowledgedAt, Long acknowledgedBy, Instant resolvedAt) {}
  public record Status(String operationalStatus, Instant schedulerHeartbeatAt, boolean heartbeatStale, String operationalExplanation, ActiveModel activeModel, Instant lastCaptureAt, Instant lastSnapshotAt, Instant lastAssessmentRefreshAt, Instant lastEligibilityCheckAt, Instant lastTrainingAttemptAt, String lastTrainingOutcome, String lastPromotionDecision, String lastPromotionReason, QueueStatus outbox, QueueStatus assessments, Readiness readiness, List<Issue> issues, Instant nextSnapshotAt, Instant nextTrainingAt, Capacity snapshots, Capacity observations) {}
  public record Job(UUID id, String type, String status, Instant startedAt, Instant completedAt, Long durationMs, String outcome, String error, Object details, String scheduleKey, boolean grouped, long executionCount, long successfulCount, long unsuccessfulCount, String triggerType, Long actorId, UUID parentJobId, long progressCurrent, Long progressTotal, Instant heartbeatAt) {}
  public record AuditEvent(long id, Instant occurredAt, String eventType, String severity, Long actorId, String correlationId, UUID jobId, UUID modelId, String modelVersion, Long customerId, String status, Long durationMs, Object details) {}
  public record AuditPage(List<AuditEvent> content, long totalElements, int totalPages, int pageNumber, int pageSize, String historicalCoverage) {}
}
