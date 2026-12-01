package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiModelDtos.*;
import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.api.admin.AiAdminDtos.Page;
import com.ognjen.diplomski.ai.lifecycle.model.AiModelService;
import com.ognjen.diplomski.ai.lifecycle.training.AiEvaluationManifestService;
import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Bounded, read-only model registry and reproducible comparison facade. */
@Service
public class AiModelRegistryService {
  private static final int TREE_NODE_LIMIT = 256;
  private static final int TREE_DEPTH_LIMIT = 32;
  private static final int COMPARISON_EXAMPLE_LIMIT = 50_000;
  private static final Set<String> PROVENANCE = Set.of("PRODUCTION", "SYNTHETIC_DEMO", "UNVERIFIED");
  private static final Set<String> DECISIONS = Set.of("PROMOTED", "REJECTED", "KEPT_ACTIVE_MODEL", "CONCURRENT_CHANGE");
  private static final Set<String> DATASET_STATUSES = Set.of("RUNNING", "EVALUATED", "PROMOTED", "REJECTED", "FAILED_RETRYABLE", "FAILED");

  private final RiskStore store;
  private final ObjectMapper json;
  private final AiModelService modelLoader;

  public AiModelRegistryService(RiskStore store, ObjectMapper json, AiModelService modelLoader) {
    this.store = store;
    this.json = json;
    this.modelLoader = modelLoader;
  }

  public Page<ModelSummary> models(
      String search,
      String provenance,
      Boolean active,
      Boolean eligible,
      String decision,
      int page,
      int size) {
    validatePage(page, size);
    provenance = validate(provenance, PROVENANCE, "provenance");
    decision = validate(decision, DECISIONS, "decision");
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (search != null && !search.isBlank()) {
      where.append(" and lower(m.model_version) like ?");
      args.add("%" + search.trim().toLowerCase(Locale.ROOT) + "%");
    }
    if (provenance != null) { where.append(" and m.provenance=?"); args.add(provenance); }
    if (active != null) { where.append(" and m.active=?"); args.add(active); }
    if (eligible != null) { where.append(" and m.eligible=?"); args.add(eligible); }
    if (decision != null) { where.append(" and m.promotion_decision=?"); args.add(decision); }
    String from = " from ai_model m left join ai_model compared on compared.version=m.compared_to_model";
    Long total = store.db().queryForObject("select count(*)" + from + where, Long.class, args.toArray());
    List<Object> pageArgs = new ArrayList<>(args);
    pageArgs.add(size);
    pageArgs.add((long) page * size);
    var rows = store.db().queryForList("select m.version,m.model_version,m.trained_at,m.provenance,"
        + "m.active,m.eligible,m.promotion_decision,m.promotion_reason,m.compared_to_model,"
        + "compared.model_version compared_model_version,m.dataset_fingerprint" + from + where
        + " order by m.trained_at desc,m.version desc limit ? offset ?", pageArgs.toArray());
    return page(rows.stream().map(this::modelSummary).toList(), total, page, size);
  }

  public ModelDetail model(UUID id) {
    Map<String, Object> row = modelRow(id);
    ModelSummary summary = modelSummary(row);
    List<String> unavailable = new ArrayList<>();
    EvaluationMetrics evaluation = evaluation(string(row.get("metrics")));
    if (evaluation == null) unavailable.add("Metrike evaluacije nisu sačuvane za ovaj model.");
    MetricSet incumbent = metrics(string(row.get("incumbent_metrics")));
    if (summary.comparedModelId() != null && incumbent == null)
      unavailable.add("Metrike tada aktivnog modela nisu sačuvane za ovaj istorijski model.");
    Map<String, Object> configuration = object(string(row.get("model_configuration")));
    if (configuration == null) unavailable.add("Konfiguracija treninga nije sačuvana za ovaj model.");
    DatasetSummary dataset = summary.datasetFingerprint() == null ? null : dataset(summary.datasetFingerprint());
    if (dataset == null) unavailable.add("Povezani skup podataka nije dostupan.");
    else if (!dataset.evaluationManifestComplete())
      unavailable.add("Reproduktivni evaluacioni manifest nije dostupan za ovaj istorijski skup.");

    DecisionTreeModel.TreeProjection tree = null;
    String treeUnavailable = null;
    try {
      tree = DecisionTreeModel.project(modelLoader.loadTrusted(id), TREE_NODE_LIMIT, TREE_DEPTH_LIMIT);
    } catch (Exception error) {
      treeUnavailable = "Stablo nije dostupno: " + safe(error);
      unavailable.add(treeUnavailable);
    }
    return new ModelDetail(summary, evaluation, incumbent, configuration, dataset, tree,
        treeUnavailable, List.copyOf(unavailable));
  }

  public Page<Activation> activations(
      UUID modelId, Instant from, Instant to, int page, int size) {
    validatePage(page, size);
    validatePeriod(from, to);
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (modelId != null) { where.append(" and a.model_id=?"); args.add(modelId); }
    if (from != null) { where.append(" and a.activated_at>=?"); args.add(Timestamp.from(from)); }
    if (to != null) { where.append(" and a.activated_at<?"); args.add(Timestamp.from(to)); }
    String joins = " from ai_model_activation a"
        + " left join ai_model previous on previous.version=a.replaced_model_id"
        + " left join ai_model replacement on replacement.version=a.replaced_by_model_id"
        + " left join app_user actor on actor.id=a.actor_id";
    Long total = store.db().queryForObject("select count(*)" + joins + where, Long.class, args.toArray());
    List<Object> pageArgs = new ArrayList<>(args); pageArgs.add(size); pageArgs.add((long) page * size);
    var rows = store.db().queryForList("select a.id,a.model_id,a.model_version,a.activated_at,"
        + "a.deactivated_at,a.replaced_model_id,previous.model_version previous_model_version,"
        + "a.replaced_by_model_id,replacement.model_version replacement_model_version,a.reason,"
        + "a.action_type,a.actor_id,trim(coalesce(actor.first_name,'') || ' ' ||"
        + " coalesce(actor.last_name,'')) actor_name" + joins + where
        + " order by a.activated_at desc,a.id desc limit ? offset ?", pageArgs.toArray());
    return page(rows.stream().map(this::activation).toList(), total, page, size);
  }

  public Page<DatasetSummary> datasets(
      String status, Instant from, Instant to, int page, int size) {
    validatePage(page, size);
    validatePeriod(from, to);
    status = validate(status, DATASET_STATUSES, "status");
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (status != null) { where.append(" and d.status=?"); args.add(status); }
    if (from != null) { where.append(" and d.created_at>=?"); args.add(Timestamp.from(from)); }
    if (to != null) { where.append(" and d.created_at<?"); args.add(Timestamp.from(to)); }
    String joins = " from ai_training_dataset d left join ai_model m on m.version=d.model_version";
    Long total = store.db().queryForObject("select count(*)" + joins + where, Long.class, args.toArray());
    List<Object> pageArgs = new ArrayList<>(args); pageArgs.add(size); pageArgs.add((long) page * size);
    var rows = store.db().queryForList(datasetColumns() + joins + where
        + " order by d.created_at desc,d.fingerprint desc limit ? offset ?", pageArgs.toArray());
    return page(rows.stream().map(this::datasetSummary).toList(), total, page, size);
  }

  public Comparison compare(UUID leftId, UUID rightId, String fingerprint) {
    if (fingerprint == null || fingerprint.isBlank())
      throw conflict("COMPARISON_DATASET_REQUIRED", "Mora biti izabran zajednički evaluacioni skup.");
    Map<String, Object> leftRow = modelRow(leftId);
    Map<String, Object> rightRow = modelRow(rightId);
    DatasetSummary dataset = dataset(fingerprint);
    if (dataset == null || !dataset.evaluationManifestComplete())
      throw conflict("COMPARISON_DATASET_UNAVAILABLE", "Izabrani skup nema reproduktivni evaluacioni manifest.");
    if (dataset.featureSchemaVersion() == null || dataset.outcomeSemantics() == null)
      throw conflict("COMPARISON_DATASET_INCOMPATIBLE", "Skup nema sačuvanu šemu funkcija ili semantiku ishoda.");
    requireCompatible(leftRow, dataset, "Levi");
    requireCompatible(rightRow, dataset, "Desni");
    if (dataset.evaluationCount() < 1 || dataset.evaluationCount() > COMPARISON_EXAMPLE_LIMIT)
      throw conflict("COMPARISON_DATASET_SIZE", "Evaluacioni skup je prazan ili prelazi bezbedni limit.");
    var rows = store.db().queryForList("select label,features from ai_training_dataset_example"
        + " where dataset_fingerprint=? and partition='EVALUATION' order by example_index", fingerprint);
    if (rows.size() != dataset.evaluationCount())
      throw conflict("COMPARISON_DATASET_INCOMPLETE", "Broj primera ne odgovara sačuvanom opisu skupa.");
    List<Example> examples = new ArrayList<>(rows.size());
    for (int index = 0; index < rows.size(); index++) {
      var row = rows.get(index);
      int label = ((Number) row.get("label")).intValue();
      if (label < 0 || label > 2) throw conflict("COMPARISON_LABEL_INVALID", "Skup sadrži nepoznatu klasu.");
      Features features;
      try { features = json.readValue(row.get("features").toString(), Features.class); }
      catch (Exception error) { throw conflict("COMPARISON_FEATURES_INVALID", "Sačuvane funkcije nisu čitljive."); }
      examples.add(new Example(index, Instant.EPOCH, features, label));
    }
    try {
      var leftTree = modelLoader.loadTrusted(leftId);
      var rightTree = modelLoader.loadTrusted(rightId);
      MetricSet leftMetrics = metrics(DecisionTreeModel.evaluate(examples,
          example -> DecisionTreeModel.predict(leftTree, example.features())));
      MetricSet rightMetrics = metrics(DecisionTreeModel.evaluate(examples,
          example -> DecisionTreeModel.predict(rightTree, example.features())));
      return new Comparison(fingerprint, examples.size(), dataset.featureSchemaVersion(),
          dataset.outcomeSemantics(), modelSummary(leftRow), leftMetrics,
          modelSummary(rightRow), rightMetrics);
    } catch (ResponseStatusException error) {
      throw error;
    } catch (Exception error) {
      throw conflict("MODEL_ARTIFACT_UNAVAILABLE", "Jedan od modela nema bezbedno čitljiv artefakt.");
    }
  }

  private void requireCompatible(Map<String, Object> model, DatasetSummary dataset, String side) {
    Integer schema = nullableInteger(model.get("feature_schema_version"));
    String semantics = string(model.get("outcome_semantics"));
    if (!Objects.equals(schema, dataset.featureSchemaVersion())
        || !Objects.equals(semantics, dataset.outcomeSemantics()))
      throw conflict("COMPARISON_MODEL_INCOMPATIBLE",
          side + " model nema kompatibilnu šemu funkcija i semantiku ishoda.");
  }

  private Map<String, Object> modelRow(UUID id) {
    var rows = store.db().queryForList("select m.version,m.model_version,m.trained_at,m.provenance,"
        + "m.active,m.eligible,m.promotion_decision,m.promotion_reason,m.compared_to_model,"
        + "compared.model_version compared_model_version,m.dataset_fingerprint,m.metrics,"
        + "m.incumbent_metrics,m.model_configuration,m.feature_schema_version,m.outcome_semantics"
        + " from ai_model m left join ai_model compared on compared.version=m.compared_to_model"
        + " where m.version=?", id);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AI model not found");
    return rows.getFirst();
  }

  private DatasetSummary dataset(String fingerprint) {
    var rows = store.db().queryForList(datasetColumns()
        + " from ai_training_dataset d left join ai_model m on m.version=d.model_version"
        + " where d.fingerprint=?", fingerprint);
    return rows.isEmpty() ? null : datasetSummary(rows.getFirst());
  }

  private static String datasetColumns() {
    return "select d.fingerprint,d.status,d.mature_count,d.training_count,d.evaluation_count,"
        + "d.class_distribution,d.training_class_distribution,d.evaluation_class_distribution,"
        + "d.first_snapshot_at,d.last_snapshot_at,d.created_at,d.completed_at,d.attempts,"
        + "d.decision_reason,d.model_version,m.model_version model_human_version,"
        + "d.feature_schema_version,d.feature_names,d.outcome_semantics,d.evaluation_manifest_complete";
  }

  private ModelSummary modelSummary(Map<String, Object> row) {
    return new ModelSummary((UUID) row.get("version"), string(row.get("model_version")),
        instant(row.get("trained_at")), string(row.get("provenance")), bool(row.get("active")),
        bool(row.get("eligible")), string(row.get("promotion_decision")),
        string(row.get("promotion_reason")), (UUID) row.get("compared_to_model"),
        string(row.get("compared_model_version")), string(row.get("dataset_fingerprint")));
  }

  private DatasetSummary datasetSummary(Map<String, Object> row) {
    return new DatasetSummary(string(row.get("fingerprint")), string(row.get("status")),
        integer(row.get("mature_count")), integer(row.get("training_count")),
        integer(row.get("evaluation_count")), integers(row.get("class_distribution")),
        nullableIntegers(row.get("training_class_distribution")),
        nullableIntegers(row.get("evaluation_class_distribution")),
        instant(row.get("first_snapshot_at")), instant(row.get("last_snapshot_at")),
        instant(row.get("created_at")), instant(row.get("completed_at")),
        integer(row.get("attempts")), string(row.get("decision_reason")),
        (UUID) row.get("model_version"), string(row.get("model_human_version")),
        nullableInteger(row.get("feature_schema_version")), strings(row.get("feature_names")),
        string(row.get("outcome_semantics")), bool(row.get("evaluation_manifest_complete")));
  }

  private Activation activation(Map<String, Object> row) {
    String actor = string(row.get("actor_name"));
    return new Activation(((Number) row.get("id")).longValue(), (UUID) row.get("model_id"),
        string(row.get("model_version")), instant(row.get("activated_at")),
        instant(row.get("deactivated_at")), (UUID) row.get("replaced_model_id"),
        string(row.get("previous_model_version")), (UUID) row.get("replaced_by_model_id"),
        string(row.get("replacement_model_version")), string(row.get("reason")),
        string(row.get("action_type")), nullableLong(row.get("actor_id")),
        actor == null || actor.isBlank() ? null : actor);
  }

  private EvaluationMetrics evaluation(String value) {
    if (value == null) return null;
    try {
      Evaluation source = json.readValue(value, Evaluation.class);
      return new EvaluationMetrics(source.trainingCount(), metrics(source.tree()),
          metrics(source.baseline()), source.eligible(), source.reason(), source.trainOutcomeEnd(),
          source.evaluationStart(), source.observedThrough(), source.algorithm());
    } catch (Exception ignored) { return null; }
  }

  private MetricSet metrics(String value) {
    if (value == null) return null;
    try { return metrics(json.readValue(value, Metrics.class)); }
    catch (Exception ignored) { return null; }
  }

  private static MetricSet metrics(Metrics value) {
    return value == null ? null : new MetricSet(value.count(), value.confusion(), value.precision(),
        value.recall(), value.f1(), value.macroF1(), value.distribution());
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> object(String value) {
    if (value == null) return null;
    try { return json.readValue(value, Map.class); }
    catch (Exception ignored) { return null; }
  }

  private List<Integer> integers(Object value) {
    if (value == null) return List.of();
    try { return Arrays.stream(json.readValue(value.toString(), int[].class)).boxed().toList(); }
    catch (Exception ignored) { return List.of(); }
  }

  private List<Integer> nullableIntegers(Object value) {
    return value == null ? null : integers(value);
  }

  private List<String> strings(Object value) {
    if (value == null) return null;
    try { return List.of(json.readValue(value.toString(), String[].class)); }
    catch (Exception ignored) { return null; }
  }

  private static void validatePage(int page, int size) {
    if (page < 0 || size < 1 || size > 100)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "page must be >= 0 and size between 1 and 100");
  }

  private static void validatePeriod(Instant from, Instant to) {
    if (from != null && to != null && !from.isBefore(to))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from must be before to");
  }

  private static String validate(String value, Set<String> allowed, String name) {
    if (value == null || value.isBlank()) return null;
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    if (!allowed.contains(normalized))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported " + name);
    return normalized;
  }

  private static ResponseStatusException conflict(String code, String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, code + ": " + message);
  }

  private static <T> Page<T> page(List<T> content, Long total, int page, int size) {
    long count = total == null ? 0 : total;
    int pages = count == 0 ? 0 : (int) ((count + size - 1) / size);
    return new Page<>(content, count, pages, page, size);
  }

  private static String safe(Exception error) {
    String value = error.getMessage();
    if (value == null || value.isBlank()) value = error.getClass().getSimpleName();
    return value.length() > 300 ? value.substring(0, 300) : value;
  }

  private static String string(Object value) { return value == null ? null : value.toString(); }
  private static int integer(Object value) { return value == null ? 0 : ((Number) value).intValue(); }
  private static Integer nullableInteger(Object value) { return value == null ? null : ((Number) value).intValue(); }
  private static Long nullableLong(Object value) { return value == null ? null : ((Number) value).longValue(); }
  private static boolean bool(Object value) { return value != null && (Boolean) value; }
  private static Instant instant(Object value) {
    return value instanceof Timestamp timestamp ? timestamp.toInstant()
        : value instanceof OffsetDateTime offset ? offset.toInstant()
        : value instanceof Instant instant ? instant : null;
  }
}
