package com.ognjen.diplomski.ai.lifecycle.training;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.domain.CustomerFeatures;
import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.service.AiSettingService;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Builds a bounded rolling point-in-time dataset and decides whether it is new and trainable. */
@Service
public class AiTrainingEligibilityService {
  public record Result(
      boolean eligible, String reason, String fingerprint, int matureCount, int trainingCount,
      int evaluationCount, int newMatureCount, int[] distribution,
      DecisionTreeModel.Prepared prepared, AiEffectiveConfiguration configuration) {
    public Result(boolean eligible, String reason, String fingerprint, int matureCount,
        int trainingCount, int evaluationCount, int newMatureCount, int[] distribution,
        DecisionTreeModel.Prepared prepared) {
      this(eligible, reason, fingerprint, matureCount, trainingCount, evaluationCount,
          newMatureCount, distribution, prepared, null);
    }
  }

  public record Preview(
      Result result, int snapshotCount, int coveredSnapshotCount, int uncoveredSnapshotCount,
      int[] trainingDistribution, int[] evaluationDistribution, List<String> blockers) {}

  private final RiskStore store;
  private final AiSettingService settings;
  private final int legacyMaxRetries;

  @Autowired
  public AiTrainingEligibilityService(
      RiskStore store, AiSettingService settings,
      @Value("${ai.lifecycle.max-retries:3}") int maxRetries) {
    this.store = store;
    this.settings = settings;
    this.legacyMaxRetries = maxRetries;
  }

  /** Retained for focused legacy tests; production always injects dynamic settings. */
  public AiTrainingEligibilityService(RiskStore store, int maxRetries) {
    this.store = store;
    this.settings = null;
    this.legacyMaxRetries = maxRetries;
  }

  public Result check(Instant now) { return evaluate(now, configuration(now)).result(); }
  public Result check(Instant now, AiEffectiveConfiguration configuration) {
    return evaluate(now, configuration).result();
  }
  public Preview preview(Instant now) { return evaluate(now, configuration(now)); }

  private Preview evaluate(Instant now, AiEffectiveConfiguration configuration) {
    Instant windowStart = now.minus(configuration.trainingWindow());
    Instant matureThrough = now.minus(Duration.ofDays(configuration.outcomeMaturityDays()));
    long snapshotCount = Objects.requireNonNull(store.db().queryForObject(
        "select count(*) from ai_risk_snapshot where at>=? and at<=?", Long.class,
        Timestamp.from(windowStart), Timestamp.from(matureThrough)));
    if (snapshotCount > configuration.maximumSnapshots())
      return unavailable("Snapshot working set exceeds the configured "
          + configuration.maximumSnapshots() + "-row limit", snapshotCount, configuration);

    long orderCount = Objects.requireNonNull(store.db().queryForObject(
        "select count(*) from ai_order_observation where created_at>=? and created_at<=?"
            + " and observed_at<=?", Long.class, Timestamp.from(windowStart),
        Timestamp.from(now), Timestamp.from(now)));
    if (orderCount > configuration.maximumObservations())
      return unavailable("Order-observation working set exceeds the configured "
          + configuration.maximumObservations() + "-row limit", snapshotCount, configuration);

    List<Instant> captures = store.db().query(
        "select at from ai_capture_run where at>=? and at<=? order by at",
        (row, index) -> row.getTimestamp(1).toInstant(), Timestamp.from(windowStart),
        Timestamp.from(now));
    List<Order> boundedOrders = store.orders(windowStart, now,
        configuration.maximumObservations() + 1);
    if (boundedOrders.size() > configuration.maximumObservations())
      return unavailable("Order-observation working set changed above the configured limit",
          snapshotCount, configuration);
    Map<Long, List<Order>> orders = boundedOrders.stream()
        .collect(Collectors.groupingBy(Order::customerId));
    List<Example> loaded = store.db().query(
        "select customer_id,at,features from ai_risk_snapshot where at>=? and at<=?"
            + " order by at,customer_id limit ?",
        (row, index) -> {
          Example base = new Example(row.getLong(1), row.getTimestamp(2).toInstant(),
              store.read(row.getString(3), Features.class), 0);
          return new Example(base.customerId(), base.at(), base.features(),
              CustomerFeatures.label(base, orders.getOrDefault(base.customerId(), List.of()),
                  configuration.outcomeMaturityDays()));
        }, Timestamp.from(windowStart), Timestamp.from(matureThrough),
        configuration.maximumSnapshots() + 1);
    if (loaded.size() > configuration.maximumSnapshots())
      return unavailable("Snapshot working set changed above the configured limit",
          snapshotCount, configuration);

    List<Example> examples = loaded.stream()
        .filter(example -> CaptureCoverage.covers(example.at(), captures,
            configuration.outcomeMaturityDays(), configuration.maximumCaptureGap()))
        .toList();
    DecisionTreeModel.PreparationAnalysis analysis = DecisionTreeModel.analyze(examples, now,
        DecisionTreeModel.TrainingOptions.from(configuration));
    DecisionTreeModel.Prepared prepared = analysis.prepared();
    String fingerprint = TrainingDatasetFingerprint.create(
        prepared, configuration.trainingFingerprintValues());
    int[] distribution = analysis.selectedDistribution();
    if (!analysis.blockers().isEmpty()) {
      Result result = new Result(false, analysis.failureReason(), null, prepared.selected().size(),
          prepared.training().size(), prepared.evaluation().size(), 0, distribution, prepared,
          configuration);
      return preview(result, snapshotCount, examples.size(), analysis, analysis.blockers());
    }

    Integer previous = store.db().query(
        "select max(mature_count) from ai_training_dataset where status in"
            + " ('EVALUATED','PROMOTED','REJECTED','FAILED')",
        rows -> rows.next() ? (Integer) rows.getObject(1) : null);
    int newCount = Math.max(0, prepared.selected().size() - (previous == null ? 0 : previous));
    List<Map<String, Object>> existing = store.db().queryForList(
        "select status,attempts,retry_after from ai_training_dataset where fingerprint=?",
        fingerprint);
    if (!existing.isEmpty()) {
      Map<String, Object> row = existing.getFirst();
      boolean retryable = "FAILED_RETRYABLE".equals(row.get("status"))
          && ((Number) row.get("attempts")).intValue() < configuration.maximumAttempts()
          && row.get("retry_after") != null
          && !((Timestamp) row.get("retry_after")).toInstant().isAfter(now);
      if (!retryable) {
        Result result = new Result(false, "Podaci nisu promenjeni od prethodne obuke.",
            fingerprint, prepared.selected().size(), prepared.training().size(),
            prepared.evaluation().size(), 0, distribution, prepared, configuration);
        return preview(result, snapshotCount, examples.size(), analysis, List.of(result.reason()));
      }
    }
    Long running = store.db().queryForObject(
        "select count(*) from ai_job_execution where job_type='TRAINING' and status='RUNNING'",
        Long.class);
    if (running != null && running > 0) {
      Result result = new Result(false, "Drugi proces obuke je već u toku.", fingerprint,
          prepared.selected().size(), prepared.training().size(), prepared.evaluation().size(),
          newCount, distribution, prepared, configuration);
      return preview(result, snapshotCount, examples.size(), analysis, List.of(result.reason()));
    }
    Result result = new Result(true,
        "Novi sazreli istorijski primeri ispunjavaju uslove za obuku.", fingerprint,
        prepared.selected().size(), prepared.training().size(), prepared.evaluation().size(),
        newCount, distribution, prepared, configuration);
    return preview(result, snapshotCount, examples.size(), analysis, List.of());
  }

  private static Preview unavailable(
      String reason, long snapshots, AiEffectiveConfiguration configuration) {
    Result result = new Result(false, reason, null, 0, 0, 0, 0, new int[3], null,
        configuration);
    int total = Math.toIntExact(Math.min(Integer.MAX_VALUE, snapshots));
    return new Preview(result, total, 0, total, new int[3], new int[3], List.of(reason));
  }

  private static Preview preview(Result result, long snapshots, int covered,
      DecisionTreeModel.PreparationAnalysis analysis, List<String> blockers) {
    int total = Math.toIntExact(Math.min(Integer.MAX_VALUE, snapshots));
    List<String> all = new ArrayList<>(blockers);
    if (covered < total)
      all.add((total - covered) + " snimaka nema potpunu capture pokrivenost za period ishoda.");
    return new Preview(result, total, covered, Math.max(0, total - covered),
        analysis.trainingDistribution(), analysis.evaluationDistribution(), List.copyOf(all));
  }

  private AiEffectiveConfiguration configuration(Instant now) {
    if (settings != null) return settings.snapshot();
    return new AiEffectiveConfiguration(now, 50_000, 500_000, Duration.ofDays(365),
        150, 90, 30, 10, 0.7, 60, 0.02, 0.4, 0.02, 0.05, "GINI", 5, 16, 10,
        90, 3, Duration.ofHours(36), 100, 500, legacyMaxRetries, Duration.ofHours(1),
        "0 15 2 * * *", "0 0 3 * * SUN", ZoneId.of("Europe/Belgrade"),
        Duration.ofMinutes(1), false, false, false, Map.of());
  }
}
