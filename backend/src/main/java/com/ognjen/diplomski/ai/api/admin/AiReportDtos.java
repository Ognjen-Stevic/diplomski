package com.ognjen.diplomski.ai.api.admin;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class AiReportDtos {
  private AiReportDtos() {}

  public record Counts(
      long processedRequisitions,
      long generatedAssessments,
      long operationalErrors,
      long retryAttempts,
      long trainingAttempts,
      long promotedModels,
      long rejectedModels,
      long keptActiveModels) {}

  public record TrainingDecision(
      UUID jobId,
      Instant startedAt,
      Instant completedAt,
      String status,
      String outcome,
      String datasetFingerprint,
      UUID modelId,
      String modelVersion,
      String promotionDecision,
      String promotionReason) {}

  public record RiskTrend(
      LocalDate date,
      UUID modelId,
      String modelVersion,
      String provenance,
      long low,
      long medium,
      long high,
      long unavailableOrInsufficient) {}

  public record HighRiskTransition(
      long customerId,
      String customerName,
      Instant assessedAt,
      String previousLevel,
      UUID modelId,
      String modelVersion,
      String provenance,
      boolean contactRecorded,
      String latestActivityType,
      Instant latestActivityAt) {}

  public record OperationalReport(
      Instant from,
      Instant to,
      Instant generatedAt,
      String intervalSemantics,
      Counts counts,
      List<TrainingDecision> trainingDecisions,
      List<RiskTrend> riskTrend,
      List<HighRiskTransition> highRiskTransitions,
      List<String> historicalLimitations) {}

  public record ExportFile(byte[] content, String contentType, String filename) {}
}
