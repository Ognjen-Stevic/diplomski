package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.lifecycle.model.AiModelService;
import com.ognjen.diplomski.ai.lifecycle.training.AiEvaluationManifestService;
import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class AiModelRegistryServiceTests {
  private final ObjectMapper json = new ObjectMapper();
  private RiskStore store;
  private JdbcTemplate db;
  private AiModelService loader;
  private AiModelRegistryService service;

  @BeforeEach
  void setUp() {
    store = mock(RiskStore.class);
    db = mock(JdbcTemplate.class);
    loader = mock(AiModelService.class);
    when(store.db()).thenReturn(db);
    service = new AiModelRegistryService(store, json, loader);
  }

  @Test
  void registryFiltersAndPaginatesInDatabaseOrder() {
    when(db.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(21L);
    when(db.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(modelRow(UUID.randomUUID(),"V021")));

    var result = service.models("V02","UNVERIFIED",false,true,"REJECTED",1,20);

    assertEquals(21,result.totalElements());
    assertEquals(2,result.totalPages());
    assertEquals("V021",result.content().getFirst().version());
    verify(db).queryForList(contains("order by m.trained_at desc,m.version desc limit ? offset ?"),any(Object[].class));
  }

  @Test
  void detailProjectsPersistedMetricsConfigurationDatasetAndCompleteTree() throws Exception {
    UUID id = UUID.randomUUID();
    Map<String,Object> model = modelRow(id,"V004");
    Metrics metrics = metrics(30,0.8);
    Evaluation evaluation = new Evaluation(90,metrics,metrics(30,0.5),true,"passed",
        Instant.parse("2026-06-01T00:00:00Z"),Instant.parse("2026-04-01T00:00:00Z"),
        Instant.parse("2026-08-01T00:00:00Z"),"Smile CART");
    model.put("metrics",json.writeValueAsString(evaluation));
    model.put("model_configuration",json.writeValueAsString(Map.of("maxDepth",5,"splitRule","GINI")));
    model.put("dataset_fingerprint","dataset-1");
    model.put("feature_schema_version",1);
    model.put("outcome_semantics",AiEvaluationManifestService.OUTCOME_SEMANTICS);
    when(db.queryForList(anyString(),any(Object[].class)))
        .thenReturn(List.of(model),List.of(datasetRow("dataset-1",true,30)));
    when(loader.loadTrusted(id)).thenReturn(tree());

    var detail = service.model(id);

    assertEquals(0.8,detail.evaluation().model().macroF1());
    assertEquals(3,detail.evaluation().model().confusion().length);
    assertEquals(5,detail.configuration().get("maxDepth"));
    assertNotNull(detail.tree());
    assertTrue(detail.tree().nodeCount() > 1);
    assertTrue(detail.unavailableInformation().isEmpty());
  }

  @Test
  void legacyMissingMetadataIsExplicitlyUnavailableWithoutInventingValues() throws Exception {
    UUID id = UUID.randomUUID();
    Map<String,Object> model = modelRow(id,"V001");
    when(db.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(model));
    when(loader.loadTrusted(id)).thenThrow(new IllegalStateException("legacy artifact unavailable"));

    var detail = service.model(id);

    assertNull(detail.evaluation());
    assertNull(detail.configuration());
    assertNull(detail.tree());
    assertTrue(detail.unavailableInformation().stream().anyMatch(value -> value.contains("nisu sačuvane")));
    assertTrue(detail.treeUnavailableReason().contains("legacy artifact unavailable"));
  }

  @Test
  void activationAndDatasetRegistriesReturnPersistedUnknownsAsNull() {
    when(db.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(1L,1L);
    Map<String,Object> activation = new HashMap<>();
    activation.put("id",7L); activation.put("model_id",UUID.randomUUID());
    activation.put("model_version","V003"); activation.put("activated_at",Timestamp.from(Instant.now()));
    activation.put("reason","Automatska aktivacija");
    when(db.queryForList(contains("from ai_model_activation"),any(Object[].class))).thenReturn(List.of(activation));
    when(db.queryForList(contains("from ai_training_dataset"),any(Object[].class)))
        .thenReturn(List.of(datasetRow("dataset-3",false,30)));

    var activations = service.activations(null,null,null,0,20);
    var datasets = service.datasets("REJECTED",null,null,0,20);

    assertNull(activations.content().getFirst().actorId());
    assertNull(activations.content().getFirst().actionType());
    assertFalse(datasets.content().getFirst().evaluationManifestComplete());
  }

  @Test
  void comparisonEvaluatesBothTrustedModelsOnExactlyOneManifest() throws Exception {
    UUID left = UUID.randomUUID(), right = UUID.randomUUID();
    Map<String,Object> leftRow = modelRow(left,"V010");
    Map<String,Object> rightRow = modelRow(right,"V011");
    for (var row : List.of(leftRow,rightRow)) {
      row.put("feature_schema_version",AiEvaluationManifestService.FEATURE_SCHEMA_VERSION);
      row.put("outcome_semantics",AiEvaluationManifestService.OUTCOME_SEMANTICS);
    }
    var examples = evaluationRows();
    when(db.queryForList(anyString(),any(Object[].class))).thenReturn(
        List.of(leftRow),List.of(rightRow),List.of(datasetRow("shared",true,examples.size())),examples);
    var tree = tree();
    when(loader.loadTrusted(left)).thenReturn(tree);
    when(loader.loadTrusted(right)).thenReturn(tree);

    var comparison = service.compare(left,right,"shared");

    assertEquals(examples.size(),comparison.evaluationExamples());
    assertEquals(comparison.leftMetrics().macroF1(),comparison.rightMetrics().macroF1());
    assertEquals("shared",comparison.datasetFingerprint());
  }

  @Test
  void comparisonRejectsMissingManifestAndLegacyIncompatibleModel() {
    UUID left = UUID.randomUUID(), right = UUID.randomUUID();
    Map<String,Object> leftRow = modelRow(left,"V001");
    Map<String,Object> rightRow = modelRow(right,"V002");
    when(db.queryForList(anyString(),any(Object[].class))).thenReturn(
        List.of(leftRow),List.of(rightRow),List.of(datasetRow("legacy",false,30)));
    ResponseStatusException missing = assertThrows(ResponseStatusException.class,
        () -> service.compare(left,right,"legacy"));
    assertEquals(409,missing.getStatusCode().value());
    assertTrue(missing.getReason().contains("COMPARISON_DATASET_UNAVAILABLE"));

    reset(db); when(store.db()).thenReturn(db);
    when(db.queryForList(anyString(),any(Object[].class))).thenReturn(
        List.of(leftRow),List.of(rightRow),List.of(datasetRow("future",true,30)));
    ResponseStatusException incompatible = assertThrows(ResponseStatusException.class,
        () -> service.compare(left,right,"future"));
    assertTrue(incompatible.getReason().contains("COMPARISON_MODEL_INCOMPATIBLE"));
  }

  private Map<String,Object> modelRow(UUID id,String version) {
    Map<String,Object> row = new HashMap<>();
    row.put("version",id); row.put("model_version",version);
    row.put("trained_at",Timestamp.from(Instant.parse("2026-11-01T00:00:00Z")));
    row.put("provenance","UNVERIFIED"); row.put("active",false); row.put("eligible",true);
    row.put("promotion_decision","REJECTED"); row.put("promotion_reason","test");
    return row;
  }

  private Map<String,Object> datasetRow(String fingerprint,boolean complete,int evaluationCount) {
    Map<String,Object> row = new HashMap<>();
    row.put("fingerprint",fingerprint); row.put("status","REJECTED");
    row.put("mature_count",120); row.put("training_count",90);
    row.put("evaluation_count",evaluationCount); row.put("class_distribution","[40,40,40]");
    row.put("training_class_distribution","[30,30,30]");
    row.put("evaluation_class_distribution","[10,10,10]");
    row.put("created_at",Timestamp.from(Instant.parse("2026-10-01T00:00:00Z")));
    row.put("attempts",1); row.put("feature_schema_version",1);
    row.put("feature_names",json.writeValueAsString(Features.NAMES));
    row.put("outcome_semantics",AiEvaluationManifestService.OUTCOME_SEMANTICS);
    row.put("evaluation_manifest_complete",complete);
    return row;
  }

  private List<Map<String,Object>> evaluationRows() {
    List<Map<String,Object>> rows = new ArrayList<>();
    for (int label=0;label<3;label++) for (int index=0;index<10;index++)
      rows.add(new HashMap<>(Map.of("label",label,"features",json.writeValueAsString(features(label)))));
    return rows;
  }

  private smile.classification.DecisionTree tree() {
    List<Example> training = new ArrayList<>(), evaluation = new ArrayList<>();
    Instant at = Instant.parse("2025-01-01T00:00:00Z");
    for (int label=0;label<3;label++) for (int index=0;index<30;index++)
      training.add(new Example(label*100L+index,at.plusSeconds(label*1000L+index),features(label),label));
    for (int label=0;label<3;label++) for (int index=0;index<10;index++)
      evaluation.add(new Example(label*100L+index,at.plusSeconds(10_000L+label*1000L+index),features(label),label));
    List<Example> selected = new ArrayList<>(training); selected.addAll(evaluation);
    return DecisionTreeModel.train(new DecisionTreeModel.Prepared(selected,training,evaluation,
        evaluation.getFirst().at()),Instant.parse("2026-01-01T00:00:00Z")).tree();
  }

  private static Features features(int label) {
    double value = 5 + label * 100;
    return new Features(value,7,5,10,15,value,100,400);
  }

  private static Metrics metrics(int count,double macro) {
    return new Metrics(count,new int[][]{{10,0,0},{0,10,0},{0,0,10}},
        new double[]{macro,macro,macro},new double[]{macro,macro,macro},
        new double[]{macro,macro,macro},macro,new int[]{10,10,10});
  }
}
