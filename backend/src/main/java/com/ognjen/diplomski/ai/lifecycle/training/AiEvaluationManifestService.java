package com.ognjen.diplomski.ai.lifecycle.training;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.stereotype.Service;

/** Persists an identifier-free, immutable-by-convention manifest for reproducible evaluation. */
@Service
public class AiEvaluationManifestService {
  public static final int FEATURE_SCHEMA_VERSION = 1;
  public static final String OUTCOME_SEMANTICS =
      "FUTURE_60D_COMPLETED_NORMAL_VOLUME_V1";

  private final RiskStore store;

  public AiEvaluationManifestService(RiskStore store) {
    this.store = store;
  }

  public void persist(String fingerprint, DecisionTreeModel.Prepared prepared) {
    persist(fingerprint, prepared, OUTCOME_SEMANTICS);
  }

  public void persist(
      String fingerprint, DecisionTreeModel.Prepared prepared, String outcomeSemantics) {
    Objects.requireNonNull(fingerprint, "fingerprint");
    Objects.requireNonNull(prepared, "prepared");
    Set<Example> training = new HashSet<>(prepared.training());
    List<Object[]> rows = new ArrayList<>(prepared.selected().size());
    for (int index = 0; index < prepared.selected().size(); index++) {
      Example example = prepared.selected().get(index);
      rows.add(
          new Object[] {
            fingerprint,
            index,
            Timestamp.from(example.at()),
            training.contains(example) ? "TRAINING" : "EVALUATION",
            example.label(),
            store.json(example.features())
          });
    }

    store
        .db()
        .update(
            "update ai_training_dataset set feature_schema_version=?,feature_names=?::jsonb,"
                + "outcome_semantics=?,training_class_distribution=?,"
                + "evaluation_class_distribution=?,evaluation_manifest_complete=false"
                + " where fingerprint=?",
            FEATURE_SCHEMA_VERSION,
            store.json(Features.NAMES),
            outcomeSemantics,
            store.json(distribution(prepared.training())),
            store.json(distribution(prepared.evaluation())),
            fingerprint);
    store
        .db()
        .batchUpdate(
            "insert into ai_training_dataset_example(dataset_fingerprint,example_index,snapshot_at,"
                + "partition,label,features) values (?,?,?,?,?,?::jsonb) on conflict do nothing",
            rows);
    Long count =
        store
            .db()
            .queryForObject(
                "select count(*) from ai_training_dataset_example where dataset_fingerprint=?",
                Long.class,
                fingerprint);
    if (count == null || count != prepared.selected().size())
      throw new IllegalStateException("Evaluation manifest is incomplete");
    store
        .db()
        .update(
            "update ai_training_dataset set evaluation_manifest_complete=true where fingerprint=?",
            fingerprint);
  }

  private static int[] distribution(List<Example> examples) {
    int[] result = new int[3];
    examples.forEach(example -> result[example.label()]++);
    return result;
  }
}
