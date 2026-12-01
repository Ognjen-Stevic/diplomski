package com.ognjen.diplomski.ai.api.admin;

import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AiModelDtos {
  private AiModelDtos() {}

  public record ModelSummary(
      UUID id,
      String version,
      Instant trainedAt,
      String provenance,
      boolean active,
      boolean eligible,
      String promotionDecision,
      String promotionReason,
      UUID comparedModelId,
      String comparedModelVersion,
      String datasetFingerprint) {}

  public record MetricSet(
      int count,
      int[][] confusion,
      double[] precision,
      double[] recall,
      double[] f1,
      double macroF1,
      int[] distribution) {}

  public record EvaluationMetrics(
      int trainingCount,
      MetricSet model,
      MetricSet baseline,
      boolean eligible,
      String reason,
      Instant trainOutcomeEnd,
      Instant evaluationStart,
      Instant observedThrough,
      String algorithm) {}

  public record DatasetSummary(
      String fingerprint,
      String status,
      int matureCount,
      int trainingCount,
      int evaluationCount,
      List<Integer> classDistribution,
      List<Integer> trainingClassDistribution,
      List<Integer> evaluationClassDistribution,
      Instant firstSnapshotAt,
      Instant lastSnapshotAt,
      Instant createdAt,
      Instant completedAt,
      int attempts,
      String decisionReason,
      UUID modelId,
      String modelVersion,
      Integer featureSchemaVersion,
      List<String> featureNames,
      String outcomeSemantics,
      boolean evaluationManifestComplete) {}

  public record ModelDetail(
      ModelSummary model,
      EvaluationMetrics evaluation,
      MetricSet incumbentMetrics,
      Map<String, Object> configuration,
      DatasetSummary dataset,
      DecisionTreeModel.TreeProjection tree,
      String treeUnavailableReason,
      List<String> unavailableInformation) {}

  public record Activation(
      long id,
      UUID modelId,
      String modelVersion,
      Instant activatedAt,
      Instant deactivatedAt,
      UUID previousModelId,
      String previousModelVersion,
      UUID replacementModelId,
      String replacementModelVersion,
      String reason,
      String actionType,
      Long actorId,
      String actorName) {}

  public record Comparison(
      String datasetFingerprint,
      int evaluationExamples,
      Integer featureSchemaVersion,
      String outcomeSemantics,
      ModelSummary leftModel,
      MetricSet leftMetrics,
      ModelSummary rightModel,
      MetricSet rightMetrics) {}
}
