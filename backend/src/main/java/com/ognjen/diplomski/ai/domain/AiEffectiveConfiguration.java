package com.ognjen.diplomski.ai.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.LinkedHashMap;

/** Immutable settings snapshot captured at the beginning of one AI operation. */
public record AiEffectiveConfiguration(
    Instant capturedAt,
    int maximumSnapshots,
    int maximumObservations,
    Duration trainingWindow,
    int minimumSelectedExamples,
    int minimumTrainingExamples,
    int minimumEvaluationExamples,
    int minimumExamplesPerClass,
    double chronologicalSplitRatio,
    int outcomeMaturityDays,
    double baselineMacroF1Improvement,
    double baselineMinimumRecall,
    double activeMacroF1Improvement,
    double activeMaximumRecallDecrease,
    String splitRule,
    int treeMaximumDepth,
    int treeMaximumNodes,
    int treeNodeSize,
    int minimumRelationshipDays,
    int minimumOrders90Days,
    Duration maximumCaptureGap,
    int queueBatchSize,
    int assessmentRefreshBatchSize,
    int maximumAttempts,
    Duration trainingLease,
    String snapshotCron,
    String trainingCron,
    ZoneId timeZone,
    Duration captureInterval,
    boolean automaticTrainingPaused,
    boolean snapshotsPaused,
    boolean automaticProcessingPaused,
    Map<String, String> values) {

  public AiEffectiveConfiguration {
    values = Map.copyOf(values);
  }

  public String outcomeSemantics() {
    return "FUTURE_" + outcomeMaturityDays + "D_COMPLETED_NORMAL_VOLUME_V1";
  }

  public Map<String, String> trainingFingerprintValues() {
    Map<String, String> result = new LinkedHashMap<>();
    values.forEach((key, value) -> {
      if (key.startsWith("training.") || key.startsWith("gates.")
          || key.startsWith("tree.") || key.startsWith("assessment.")
          || key.equals("capture.maximum-continuity-gap")) result.put(key, value);
    });
    return Map.copyOf(result);
  }
}
