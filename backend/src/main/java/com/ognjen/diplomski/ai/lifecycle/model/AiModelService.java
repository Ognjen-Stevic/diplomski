package com.ognjen.diplomski.ai.lifecycle.model;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.model.DecisionTreeArtifactCodec;
import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.lifecycle.training.AiEvaluationManifestService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import smile.classification.DecisionTree;

/** Trusted model loading, read-only registry access and transactional autonomous promotion. */
@Service
public class AiModelService {
  public record Active(UUID version, String modelVersion, DecisionTree tree, String provenance) {}

  public record Availability(
      UUID registeredVersion, String provenance, Active active, String unavailableReason) {
    public boolean usable() {
      return active != null;
    }
  }

  public record Promotion(
      boolean promoted,
      String decision,
      String reason,
      UUID previousModel,
      Metrics incumbentMetrics,
      UUID refreshJobId) {}

  public record Activation(
      UUID modelId, String modelVersion, UUID previousModelId, UUID refreshJobId, String actionType) {}

  private final RiskStore store;
  private final ObjectProvider<PlatformTransactionManager> transactionManagers;
  private volatile Active cached;

  public AiModelService(
      RiskStore store,
      ObjectProvider<PlatformTransactionManager> transactionManagers) {
    this.store = store;
    this.transactionManagers = transactionManagers;
  }

  public synchronized Active active() throws Exception {
    return availability().active();
  }

  public synchronized Availability availability() {
    var rows =
        store
            .db()
            .queryForList(
                "select version,model_version,artifact,sha256,provenance from ai_model where active=true"
                    + " and eligible=true and schema_version=1");
    if (rows.isEmpty()) {
      cached = null;
      return new Availability(null, null, null, "No eligible active model is available.");
    }
    var row = rows.getFirst();
    UUID version = (UUID) row.get("version");
    String modelVersion = (String) row.get("model_version");
    String provenance = (String) row.get("provenance");
    if (cached != null && cached.version().equals(version))
      return new Availability(version, provenance, cached, null);
    try {
      byte[] artifact = (byte[]) row.get("artifact");
      if (!DecisionTreeArtifactCodec.sha256(artifact).equals(row.get("sha256")))
        return new Availability(version, provenance, null, "Model artifact checksum failed.");
      cached = new Active(version, modelVersion, DecisionTreeModel.load(artifact), provenance);
      return new Availability(version, provenance, cached, null);
    } catch (Exception error) {
      cached = null;
      String message = error.getMessage();
      return new Availability(
          version,
          provenance,
          null,
          "Model artifact could not be loaded: "
              + (message == null || message.isBlank()
                  ? error.getClass().getSimpleName()
                  : message));
    }
  }

  /** Loads a registered artifact through the same checksum and allowlist validation as activation. */
  public DecisionTree loadTrusted(UUID version) throws Exception {
    var rows =
        store
            .db()
            .queryForList(
                "select artifact,sha256,schema_version from ai_model where version=?", version);
    if (rows.isEmpty()) throw new IllegalArgumentException("Model does not exist");
    var row = rows.getFirst();
    if (((Number) row.get("schema_version")).intValue() != 1)
      throw new IllegalStateException("Unsupported model schema version");
    byte[] artifact = (byte[]) row.get("artifact");
    if (artifact == null || !DecisionTreeArtifactCodec.sha256(artifact).equals(row.get("sha256")))
      throw new IllegalStateException("Model artifact checksum failed");
    return DecisionTreeModel.load(artifact);
  }

  public Promotion promote(
      UUID candidateVersion,
      DecisionTree candidate,
      Evaluation candidateEvaluation,
      List<Example> commonEvaluation,
      String provenance)
      throws Exception {
    return promote(candidateVersion, candidate, candidateEvaluation, commonEvaluation, provenance, null, null);
  }

  public Promotion promote(
      UUID candidateVersion,
      DecisionTree candidate,
      Evaluation candidateEvaluation,
      List<Example> commonEvaluation,
      String provenance,
      UUID parentJobId)
      throws Exception {
    return promote(candidateVersion, candidate, candidateEvaluation, commonEvaluation, provenance,
        parentJobId, null);
  }

  public Promotion promote(
      UUID candidateVersion,
      DecisionTree candidate,
      Evaluation candidateEvaluation,
      List<Example> commonEvaluation,
      String provenance,
      UUID parentJobId,
      AiEffectiveConfiguration configuration)
      throws Exception {
    if (!candidateEvaluation.eligible())
      return decision(
          candidateVersion,
          false,
          "REJECTED",
          "Novi model nije prošao postojeće validacione uslove.",
          null,
          null);

    Availability incumbent = availability();
    Active previous = incumbent.active();
    Metrics incumbentMetrics = null;
    if (previous != null) {
      if (configuration != null) {
        String incumbentSemantics = store.db().queryForObject(
            "select outcome_semantics from ai_model where version=?", String.class,
            previous.version());
        if (!Objects.equals(incumbentSemantics, configuration.outcomeSemantics()))
          return decision(candidateVersion, false, "KEPT_ACTIVE_MODEL",
              "Kandidat i aktivni model imaju nekompatibilnu semantiku ishoda; automatsko poređenje nije dozvoljeno.",
              previous.version(), null);
      }
      Metrics comparison =
          DecisionTreeModel.evaluate(
              commonEvaluation, e -> DecisionTreeModel.predict(previous.tree(), e.features()));
      incumbentMetrics = comparison;
      double requiredImprovement = configuration == null ? 0.02
          : configuration.activeMacroF1Improvement();
      double allowedRecallDecrease = configuration == null ? 0.05
          : configuration.activeMaximumRecallDecrease();
      boolean meaningful = candidateEvaluation.tree().macroF1()
          > comparison.macroF1() + requiredImprovement;
      boolean noClassRegression =
          java.util.stream.IntStream.range(0, 3)
              .allMatch(
                  i ->
                      candidateEvaluation.tree().recall()[i]
                          >= comparison.recall()[i] - allowedRecallDecrease);
      if (!meaningful || !noClassRegression)
        return decision(
            candidateVersion,
            false,
            "KEPT_ACTIVE_MODEL",
            "Novi model nema dokazano poboljšanje na istom evaluacionom skupu ili pogoršava"
                + " odziv neke klase.",
            previous.version(),
            incumbentMetrics);
    }

    UUID expectedPrevious = incumbent.registeredVersion();
    String incumbentMetricsJson = incumbentMetrics == null ? null : store.json(incumbentMetrics);
    String activationReason = previous == null
        ? "Prvi upotrebljivi validirani model je automatski aktiviran."
        : "Novi model je bolji na zajedničkom evaluacionom skupu.";
    Activation activation;
    try {
      activation = switchActiveModel(candidateVersion, expectedPrevious, "AUTOMATIC_PROMOTION",
          activationReason, null, parentJobId, () -> {
            int updated = store.db().update(
                "update ai_model set promotion_decision='PROMOTED',promotion_reason=?,"
                    + "promoted_at=now(),compared_to_model=?,incumbent_metrics=?"
                    + " where version=? and eligible=true and provenance=?",
                activationReason, expectedPrevious, incumbentMetricsJson, candidateVersion, provenance);
            if (updated != 1) throw conflict("MODEL_PROMOTION_CONFLICT", "Kandidat više nije podoban za promociju.");
          });
    } catch (ResponseStatusException error) {
      if (error.getStatusCode().value() != 409) throw error;
      return decision(
          candidateVersion,
          false,
          "CONCURRENT_CHANGE",
          "Aktivni model se promenio tokom evaluacije; kandidat nije promovisan.",
          expectedPrevious,
          incumbentMetrics);
    }
    return new Promotion(
        true,
        "PROMOTED",
        previous == null
            ? "Prvi upotrebljivi validirani model je automatski aktiviran."
            : "Novi model je prošao evaluaciju i automatski je aktiviran.",
        expectedPrevious,
        incumbentMetrics,
        activation.refreshJobId());
  }

  private Promotion decision(
      UUID candidate,
      boolean promoted,
      String value,
      String reason,
      UUID previous,
      Metrics incumbentMetrics) {
    store
        .db()
        .update(
            "update ai_model set promotion_decision=?,promotion_reason=?,compared_to_model=?,"
                + "incumbent_metrics=?"
                + " where version=?",
            value,
            reason,
            previous,
            incumbentMetrics == null ? null : store.json(incumbentMetrics),
            candidate);
    return new Promotion(promoted, value, reason, previous, incumbentMetrics, null);
  }

  public void validateManualTarget(UUID target) {
    targetRow(target);
    try { loadTrusted(target); }
    catch (ResponseStatusException error) { throw error; }
    catch (Exception error) {
      throw conflict("MODEL_ARTIFACT_INVALID", "Artefakt izabranog modela nije bezbedno čitljiv.");
    }
  }

  public Activation activateManual(
      UUID target, long actorId, String reason, UUID parentJobId) {
    validateReason(reason);
    UUID expected = activeVersion();
    if (Objects.equals(expected, target))
      throw conflict("MODEL_ALREADY_ACTIVE", "Izabrani model je već aktivan.");
    return switchActiveModel(target, expected, "MANUAL_ACTIVATION", reason.trim(), actorId,
        parentJobId, () -> {});
  }

  public Activation rollback(long actorId, String reason, UUID parentJobId) {
    validateReason(reason);
    UUID expected = activeVersion();
    if (expected == null)
      throw conflict("NO_ACTIVE_MODEL", "Ne postoji aktivan model za vraćanje.");
    var rows = store.db().queryForList(
        "select replaced_model_id from ai_model_activation where model_id=? and deactivated_at is null"
            + " order by activated_at desc,id desc limit 1", expected);
    UUID previous = rows.isEmpty() ? null : (UUID) rows.getFirst().get("replaced_model_id");
    if (previous == null)
      throw conflict("NO_ROLLBACK_MODEL", "Ne postoji prethodni model koji može biti vraćen.");
    return switchActiveModel(previous, expected, "ROLLBACK", reason.trim(), actorId,
        parentJobId, () -> {});
  }

  public UUID validateRollbackTarget() {
    UUID current = activeVersion();
    if (current == null)
      throw conflict("NO_ACTIVE_MODEL", "Ne postoji aktivan model za vraćanje.");
    var rows = store.db().queryForList(
        "select replaced_model_id from ai_model_activation where model_id=? and deactivated_at is null"
            + " order by activated_at desc,id desc limit 1", current);
    UUID previous = rows.isEmpty() ? null : (UUID) rows.getFirst().get("replaced_model_id");
    if (previous == null)
      throw conflict("NO_ROLLBACK_MODEL", "Ne postoji prethodni model koji može biti vraćen.");
    validateManualTarget(previous);
    return previous;
  }

  private Activation switchActiveModel(
      UUID target,
      UUID expectedCurrent,
      String actionType,
      String reason,
      Long actorId,
      UUID parentJobId,
      Runnable beforeSwitch) {
    Activation result = new TransactionTemplate(transactionManagers.getObject()).execute(status -> {
      store.db().execute("lock table ai_model in exclusive mode");
      UUID current = activeVersion();
      if (!Objects.equals(current, expectedCurrent))
        throw conflict("ACTIVE_MODEL_CHANGED", "Aktivni model se promenio tokom zahteva.");
      Map<String, Object> targetRow = targetRow(target);
      validateArtifact(targetRow);
      beforeSwitch.run();
      String modelVersion = Objects.toString(targetRow.get("model_version"));
      if (current != null)
        store.db().update(
            "update ai_model_activation set deactivated_at=now(),replaced_by_model_id=?"
                + " where model_id=? and deactivated_at is null",
            target, current);
      store.db().update("update ai_model set active=false where active=true");
      if (store.db().update("update ai_model set active=true where version=? and eligible=true", target) != 1)
        throw conflict("MODEL_NOT_ELIGIBLE", "Izabrani model nije podoban za aktivaciju.");
      store.db().update(
          "insert into ai_model_activation(model_id,model_version,replaced_model_id,reason,actor_id,action_type)"
              + " values (?,?,?,?,?,?)",
          target, modelVersion, current, reason, actorId, actionType);
      UUID refreshJob = UUID.randomUUID();
      store.db().update(
          "insert into ai_job_execution(id,job_type,status,trigger_type,actor_id,parent_job_id,"
              + "schedule_key,command_payload) values (?,'ASSESSMENT_REFRESH','QUEUED',?,?,?,?,?::jsonb)",
          refreshJob, actorId == null ? "AUTOMATIC" : "MANUAL", actorId, parentJobId,
          "REFRESH:" + refreshJob,
          store.json(Map.of("source", actionType, "requiredModelId", target.toString())));
      store.db().update(
          "insert into ai_audit_event(event_type,severity,actor_id,correlation_id,job_id,model_id,"
              + "model_version,status,details) values ('MODEL_ACTIVATED','INFO',?,?,?,?,?,'COMPLETED',?::jsonb)",
          actorId, parentJobId == null ? refreshJob.toString() : parentJobId.toString(),
          parentJobId, target, modelVersion,
          store.json(Map.of("actionType", actionType, "reason", reason,
              "previousModelId", Objects.toString(current, ""), "refreshJobId", refreshJob)));
      return new Activation(target, modelVersion, current, refreshJob, actionType);
    });
    cached = null;
    return Objects.requireNonNull(result);
  }

  private Map<String, Object> targetRow(UUID target) {
    var rows = store.db().queryForList(
        "select version,model_version,eligible,schema_version,artifact,sha256,"
            + "feature_schema_version,outcome_semantics from ai_model where version=?", target);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AI model not found");
    Map<String, Object> row = rows.getFirst();
    if (!Boolean.TRUE.equals(row.get("eligible")))
      throw conflict("MODEL_NOT_ELIGIBLE", "Izabrani model nije podoban za aktivaciju.");
    if (!(row.get("feature_schema_version") instanceof Number featureSchema)
        || featureSchema.intValue() != AiEvaluationManifestService.FEATURE_SCHEMA_VERSION
        || !AiEvaluationManifestService.OUTCOME_SEMANTICS.equals(row.get("outcome_semantics")))
      throw conflict("MODEL_INCOMPATIBLE", "Model nije kompatibilan sa trenutnim funkcijama i ishodom.");
    return row;
  }

  private void validateArtifact(Map<String, Object> row) {
    try {
      if (((Number) row.get("schema_version")).intValue() != 1)
        throw new IllegalStateException("Unsupported model schema version");
      byte[] artifact = (byte[]) row.get("artifact");
      if (artifact == null || !DecisionTreeArtifactCodec.sha256(artifact).equals(row.get("sha256")))
        throw new IllegalStateException("Model artifact checksum failed");
      DecisionTreeModel.load(artifact);
    } catch (Exception error) {
      throw conflict("MODEL_ARTIFACT_INVALID", "Artefakt izabranog modela nije bezbedno čitljiv.");
    }
  }

  private UUID activeVersion() {
    return store.db().query("select version from ai_model where active=true",
        rows -> rows.next() ? (UUID) rows.getObject(1) : null);
  }

  private static void validateReason(String reason) {
    if (reason == null || reason.isBlank() || reason.trim().length() > 500)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Razlog je obavezan i može imati najviše 500 znakova.");
  }

  private static ResponseStatusException conflict(String code, String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, code + ": " + message);
  }

}
