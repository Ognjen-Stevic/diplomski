package com.ognjen.diplomski.ai;

import static org.junit.jupiter.api.Assertions.*;

import com.ognjen.diplomski.ai.api.admin.AiSettingDtos.UpdateRequest;
import com.ognjen.diplomski.ai.lifecycle.model.AiModelService;
import com.ognjen.diplomski.ai.lifecycle.capture.AiCaptureService;
import com.ognjen.diplomski.ai.lifecycle.scheduling.AiLifecycleScheduler;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingEligibilityService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.service.*;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Destructive only inside the dedicated schema-only local database. This class is deliberately
 * disabled unless explicitly requested and refuses every other database name.
 */
@SpringBootTest(properties = {
    "spring.flyway.enabled=false",
    "ai.lifecycle.scheduling.enabled=false",
    "ai.training.provenance=SYNTHETIC_DEMO"
})
@EnabledIfSystemProperty(named = "ai.e2e.enabled", matches = "true")
class AiIsolatedEndToEndPostgresTests {
  private static final String DATABASE = "diplomski_ai_e2e_20261130";
  private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
  private static final Instant FIRST = NOW.minus(Duration.ofDays(180));
  private static final Instant SECOND = NOW.minus(Duration.ofDays(80));
  private static final Instant THIRD = NOW.minus(Duration.ofDays(61));
  private static final long CEO_ID = 1;

  @Autowired JdbcTemplate db;
  @Autowired PasswordEncoder passwords;
  @Autowired AiCaptureService capture;
  @Autowired AiTrainingService training;
  @Autowired AiTrainingEligibilityService eligibility;
  @Autowired AiModelService models;
  @Autowired AiAssessmentService assessments;
  @Autowired AiOperationalStatusService health;
  @Autowired AiModelRegistryService registry;
  @Autowired AiOperationalReportService reports;
  @Autowired AiAdminExportService exports;
  @Autowired AiSettingService settings;
  @Autowired RiskStore store;
  @Autowired ObjectProvider<PlatformTransactionManager> transactions;
  @Value("${ai.demo.password:}") String demoPassword;

  private final AtomicLong requisitionIds = new AtomicLong(100_000);

  @Test
  void completeSyntheticLifecyclePersistsExplainableDemoState() throws Exception {
    requireIsolatedDatabase();
    assertFalse(demoPassword.isBlank(), "ai.demo.password must be supplied explicitly");
    resetIsolatedDatabase();
    seedIdentityAndConfiguration();
    seedCohort(10_000, 180, FIRST);
    seedCohort(20_000, 90, SECOND);
    seedCaptureContinuity(FIRST, NOW);

    // Actual startup recovery creates one current point-in-time snapshot per customer.
    scheduler().recover();
    long recovered = count("ai_risk_snapshot");
    assertEquals(270 + 270, recovered); // two historical cohorts plus one current cohort/customer
    scheduler().recover();
    assertEquals(recovered, count("ai_risk_snapshot"));
    assertEquals(1L, db.queryForObject(
        "select count(*) from ai_job_execution where job_type='SNAPSHOT'"
            + " and schedule_key like 'DAILY_SNAPSHOT:%'", Long.class));

    var firstPreview = eligibility.preview(NOW);
    assertTrue(firstPreview.result().eligible(), firstPreview.blockers().toString());
    assertEquals(270, firstPreview.result().matureCount());
    assertEquals(180, firstPreview.result().trainingCount());
    assertEquals(90, firstPreview.result().evaluationCount());
    assertArrayEquals(new int[] {90, 90, 90}, firstPreview.result().distribution());
    assertArrayEquals(new int[] {60, 60, 60}, firstPreview.trainingDistribution());
    assertArrayEquals(new int[] {30, 30, 30}, firstPreview.evaluationDistribution());

    var firstRun = training.checkAndTrain("DEMO:AUTOMATIC:1");
    assertTrue(firstRun.eligible());
    List<Map<String, Object>> firstModels = modelRows();
    assertEquals(1, firstModels.size());
    UUID firstModel = (UUID) firstModels.getFirst().get("version");
    awaitRefreshForModel(firstModel);
    assertEquals("SYNTHETIC_DEMO", firstModels.getFirst().get("provenance"));
    assertEquals(Boolean.TRUE, firstModels.getFirst().get("eligible"));
    assertEquals(Boolean.TRUE, firstModels.getFirst().get("active"));
    var firstDetail = registry.model(firstModel);
    assertNotNull(firstDetail.tree());
    assertNotNull(firstDetail.evaluation());
    assertTrue(firstDetail.evaluation().eligible());

    seedCohort(30_000, 90, THIRD);
    var secondPreview = eligibility.preview(NOW);
    assertTrue(secondPreview.result().eligible(), secondPreview.blockers().toString());
    assertEquals(360, secondPreview.result().matureCount());
    assertEquals(180, secondPreview.result().trainingCount());
    assertEquals(180, secondPreview.result().evaluationCount());
    assertArrayEquals(new int[] {120, 120, 120}, secondPreview.result().distribution());

    var secondRun = training.checkAndTrain("DEMO:MANUAL:2");
    assertTrue(secondRun.eligible());
    List<Map<String, Object>> both = modelRows();
    assertEquals(2, both.size());
    UUID secondModel = both.stream().map(row -> (UUID) row.get("version"))
        .filter(id -> !id.equals(firstModel)).findFirst().orElseThrow();
    assertTrue(both.stream().allMatch(row -> "SYNTHETIC_DEMO".equals(row.get("provenance"))));

    String comparisonFingerprint = Objects.toString(both.stream()
        .filter(row -> secondModel.equals(row.get("version"))).findFirst().orElseThrow()
        .get("dataset_fingerprint"));
    var comparison = registry.compare(firstModel, secondModel, comparisonFingerprint);
    assertEquals(180, comparison.evaluationExamples());

    // The second candidate passes baseline gates but cannot automatically beat a perfect incumbent.
    assertEquals("KEPT_ACTIVE_MODEL", db.queryForObject(
        "select promotion_decision from ai_model where version=?", String.class, secondModel));
    var manual = models.activateManual(secondModel, CEO_ID,
        "Izolovana demonstracija ručne aktivacije podobnog modela.", null);
    assertEquals(secondModel, manual.modelId());
    awaitCompleted(manual.refreshJobId());
    var rollback = models.rollback(CEO_ID,
        "Izolovana demonstracija kontrolisanog rollback-a.", null);
    assertEquals(firstModel, rollback.modelId());
    awaitCompleted(rollback.refreshJobId());

    var refreshed = assessments.refreshAll(NOW, false, "SYNTHETIC_DEMO", firstModel,
        (attempted, succeeded, failed) -> {});
    assertEquals(360, refreshed.attempted());
    assertEquals(360, refreshed.succeeded());
    assertEquals(0, refreshed.failed());
    assertEquals(360L, db.queryForObject(
        "select count(*) from ai_risk_assessment where status='ASSESSED'", Long.class));

    // A fresh service instance proves that the artifact and activation survive process-local cache loss.
    var restartedModels = new AiModelService(store, transactions);
    assertEquals(firstModel, Objects.requireNonNull(restartedModels.availability().active()).version());

    var report = reports.report(NOW.minus(Duration.ofDays(365)), NOW.plus(Duration.ofDays(1)));
    assertTrue(report.counts().trainingAttempts() >= 2);
    assertTrue(exports.operational(report.from(), report.to(), "csv").content().length > 100);
    assertTrue(exports.operational(report.from(), report.to(), "pdf").content().length > 100);
    assertTrue(exports.model(firstModel, "csv").content().length > 100);

    verifySettingsAndPauseResume();
    verifyInterruptedJobRecovery();
    verifyRollingWindowBeyondLifetimeLimit();
  }

  private void seedIdentityAndConfiguration() {
    db.batchUpdate("insert into role(id,name) values (?,?)", List.of(
        new Object[] {(short) 1, "CEO"}, new Object[] {(short) 2, "MANAGER"},
        new Object[] {(short) 3, "SALES_REP"}, new Object[] {(short) 4, "BOOKKEEPER"}));
    db.batchUpdate("insert into permission(id,name) values (?,?)", List.of(
        new Object[] {(short) 1, "ai.manage"}, new Object[] {(short) 2, "customers.read"}));
    db.batchUpdate("insert into role_permission(role_id,permission_id) values (?,?)", List.of(
        new Object[] {(short) 1, (short) 1}, new Object[] {(short) 1, (short) 2},
        new Object[] {(short) 2, (short) 2}, new Object[] {(short) 3, (short) 2}));
    String hash = passwords.encode(demoPassword);
    db.batchUpdate("insert into app_user(id,role_id,manager_id,first_name,last_name,email,"
        + "password_hash,active,created_at) values (?,?,?,?,?,?,?,?,?)", List.of(
        user(1, 1, null, "Demo", "CEO", "demo.ceo@local.test", hash),
        user(2, 2, null, "Demo", "Manager", "demo.manager@local.test", hash),
        user(3, 3, 2L, "Demo", "Sales", "demo.sales@local.test", hash),
        user(4, 4, null, "Demo", "Bookkeeper", "demo.bookkeeper@local.test", hash)));
    db.update("insert into product(id,code,name,price,picture_url,volume_liters,package_type,"
        + "stimulation_per_unit,manager_stimulation_per_unit,active)"
        + " values (100,'DEMO-1L','Synthetic demo product',1,'products/placeholder.jpg',1,"
        + "'BOTTLE',0,0,true)");
    db.update("insert into ai_system_state(singleton,operational_status) values (true,'STARTING')");
    db.update("insert into ai_lifecycle_lock(lock_name) values ('TRAINING')");
    settings.settings();
  }

  private AiLifecycleScheduler scheduler() {
    return new AiLifecycleScheduler(capture, assessments, training, health, settings, store,
        "Europe/Belgrade");
  }

  private void awaitCompleted(UUID jobId) throws InterruptedException {
    Instant deadline = Instant.now().plusSeconds(15);
    String status;
    do {
      status = db.queryForObject("select status from ai_job_execution where id=?", String.class,
          jobId);
      if ("COMPLETED".equals(status)) return;
      if ("FAILED".equals(status) || "ABANDONED".equals(status))
        fail("Background job " + jobId + " ended as " + status);
      Thread.sleep(100);
    } while (Instant.now().isBefore(deadline));
    fail("Background job " + jobId + " did not complete in time");
  }

  private void awaitRefreshForModel(UUID modelId) throws InterruptedException {
    UUID jobId = db.queryForObject(
        "select id from ai_job_execution where job_type='ASSESSMENT_REFRESH'"
            + " and command_payload::jsonb->>'requiredModelId'=? order by started_at desc limit 1",
        UUID.class, modelId.toString());
    awaitCompleted(Objects.requireNonNull(jobId));
  }

  private Object[] user(long id, int role, Long manager, String first, String last,
      String email, String hash) {
    return new Object[] {id, (short) role, manager, first, last, email, hash, true,
        Timestamp.from(NOW.minus(Duration.ofDays(500)))};
  }

  private void seedCohort(long firstCustomerId, int count, Instant snapshot) {
    List<Object[]> customers = new ArrayList<>();
    List<Object[]> snapshots = new ArrayList<>();
    List<OrderRow> orders = new ArrayList<>();
    for (int index = 0; index < count; index++) {
      long customer = firstCustomerId + index;
      int label = index % 3;
      int orderCount = 3 + label * 3;
      customers.add(new Object[] {customer, 3L, "Demo object " + customer,
          "Demo company " + customer, String.format("%09d", customer), "Demo address",
          "APPROVED", Timestamp.from(snapshot.minus(Duration.ofDays(200))),
          Timestamp.from(snapshot.minus(Duration.ofDays(200)))});
      for (int order = 0; order < orderCount; order++) {
        Instant at = snapshot.minus(Duration.ofDays(20L - order * 2L));
        orders.add(new OrderRow(customer, at, 100.0 / orderCount));
      }
      if (label == 0) orders.add(new OrderRow(customer, snapshot.plus(Duration.ofDays(10)), 100));
      if (label == 1) orders.add(new OrderRow(customer, snapshot.plus(Duration.ofDays(10)), 25));
      for (int order = 0; order < orderCount; order++) {
        // Keep live-assessment activity strictly after every historical outcome window.
        Instant at = NOW.minus(Duration.ofHours(2L * order));
        orders.add(new OrderRow(customer, at, 100.0 / orderCount));
      }
      String features = store.json(Map.of(
          "recencyDays", 5.0, "intervalDays", 2.0, "orders30", (double) orderCount,
          "orders60", (double) orderCount, "orders90", (double) orderCount,
          "liters60", 100.0, "priorLiters60", 100.0, "relationshipDays", 200.0));
      snapshots.add(new Object[] {customer, Timestamp.from(snapshot), features});
    }
    db.batchUpdate("insert into customer(id,sales_rep_id,object_name,company_name,pib,address,"
        + "status,created_at,updated_at) values (?,?,?,?,?,?,?,?,?)", customers);
    persistOrders(orders);
    db.batchUpdate("insert into ai_risk_snapshot(customer_id,at,features) values (?,?,?)", snapshots);
  }

  private void persistOrders(List<OrderRow> source) {
    List<Object[]> requisitions = new ArrayList<>(source.size());
    List<Object[]> items = new ArrayList<>(source.size());
    List<Object[]> observations = new ArrayList<>(source.size());
    for (OrderRow row : source) {
      long requisition = requisitionIds.incrementAndGet();
      requisitions.add(new Object[] {requisition, row.customerId(), 3L, "NORMAL",
          Timestamp.from(row.at()), Timestamp.from(row.at()), "COMPLETED"});
      items.add(new Object[] {requisition, 100L, row.liters(), 0});
      observations.add(new Object[] {requisition, row.customerId(), Timestamp.from(row.at()),
          Timestamp.from(row.at()), row.liters()});
    }
    db.batchUpdate("insert into requisition(id,customer_id,sales_rep_id,type,created_at,sent_at,status)"
        + " values (?,?,?,?,?,?,?)", requisitions);
    db.batchUpdate("insert into requisition_item(requisition_id,product_id,quantity,stimulation_per_unit)"
        + " values (?,?,?,?)", items);
    db.batchUpdate("insert into ai_order_observation(requisition_id,customer_id,created_at,observed_at,liters)"
        + " values (?,?,?,?,?)", observations);
  }

  private void seedCaptureContinuity(Instant from, Instant through) {
    List<Object[]> captures = new ArrayList<>();
    for (Instant at = from; !at.isAfter(through); at = at.plus(Duration.ofDays(1)))
      captures.add(new Object[] {Timestamp.from(at)});
    db.batchUpdate("insert into ai_capture_run(at) values (?) on conflict do nothing", captures);
  }

  private void verifySettingsAndPauseResume() {
    AppUserPrincipal ceo = new AppUserPrincipal(CEO_ID, "demo.ceo@local.test", "", "Demo", "CEO",
        true, List.of(new SimpleGrantedAuthority("ROLE_CEO"),
            new SimpleGrantedAuthority("ai.manage")));
    var paused = settings.pause("SNAPSHOTS", true, "Izolovani test pauze.", ceo);
    assertEquals("true", paused.currentValue());
    assertTrue(settings.schedulePreview(NOW).snapshotsPaused());
    var resumed = settings.pause("SNAPSHOTS", false, "Izolovani test nastavka.", ceo);
    assertEquals("false", resumed.currentValue());
    assertThrows(Exception.class, () -> settings.update("training.minimum-selected-examples",
        new UpdateRequest("1", "Nevažeća izolovana vrednost.", null), ceo));
  }

  private void verifyInterruptedJobRecovery() {
    UUID interrupted = UUID.randomUUID();
    db.update("insert into ai_job_execution(id,job_type,status,started_at,owner_id)"
        + " values (?,'SNAPSHOT','RUNNING',?,?)", interrupted,
        Timestamp.from(NOW.minus(Duration.ofHours(3))), interrupted);
    training.recoverAbandonedWork();
    assertEquals("ABANDONED", db.queryForObject(
        "select status from ai_job_execution where id=?", String.class, interrupted));
  }

  private void verifyRollingWindowBeyondLifetimeLimit() {
    db.update("insert into ai_risk_snapshot(customer_id,at,features)"
        + " select 10000,?::timestamptz-(n*interval '1 minute'),? from generate_series(1,50001) n",
        Timestamp.from(NOW.minus(Duration.ofDays(800))), store.json(Map.of(
            "recencyDays", 5.0, "intervalDays", 2.0, "orders30", 3.0, "orders60", 3.0,
            "orders90", 3.0, "liters60", 100.0, "priorLiters60", 100.0,
            "relationshipDays", 200.0)));
    assertTrue(count("ai_risk_snapshot") > 50_000);
    assertEquals(360, eligibility.preview(NOW).snapshotCount());
  }

  private List<Map<String, Object>> modelRows() {
    return db.queryForList("select version,model_version,provenance,eligible,active,"
        + "promotion_decision,dataset_fingerprint,metrics from ai_model order by trained_at,version");
  }

  private long count(String table) {
    if (!Set.of("ai_risk_snapshot").contains(table)) throw new IllegalArgumentException();
    return Objects.requireNonNull(db.queryForObject("select count(*) from " + table, Long.class));
  }

  private void requireIsolatedDatabase() {
    assertEquals(DATABASE, db.queryForObject("select current_database()", String.class),
        "Refusing destructive demo fixture outside the dedicated isolated database");
  }

  private void resetIsolatedDatabase() {
    db.execute("truncate table ai_assessment_work,ai_audit_event,ai_capture_run,ai_job_execution,"
        + "ai_lifecycle_lock,ai_model_activation,ai_order_observation,ai_outbox_event,"
        + "ai_risk_activity,ai_risk_assessment,ai_risk_history,ai_risk_snapshot,"
        + "ai_setting_history,ai_system_issue,ai_system_state,ai_training_dataset_example,"
        + "ai_training_dataset,ai_model,ai_setting,requisition,customer,product,app_user,"
        + "role_permission,permission,role restart identity cascade");
    db.execute("alter sequence ai_model_human_version_seq restart with 1");
  }

  private record OrderRow(long customerId, Instant at, double liters) {}
}
