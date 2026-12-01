package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiCommandDtos.*;
import static com.ognjen.diplomski.ai.support.AiErrorMessages.safe;

import com.ognjen.diplomski.ai.lifecycle.model.AiModelService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingEligibilityService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Durable PostgreSQL command submission and claiming; process memory is never job authority. */
@Service
public class AiCommandService {
  private static final Set<String> COMMAND_TYPES = Set.of(
      "MANUAL_TRAINING", "MODEL_ACTIVATION", "MODEL_ROLLBACK", "ASSESSMENT_REFRESH", "QUEUE_RETRY");
  private final RiskStore store;
  private final ObjectMapper json;
  private final AiTrainingService training;
  private final AiTrainingEligibilityService eligibility;
  private final AiModelService models;
  private final AiAssessmentService assessments;
  private final ObjectProvider<PlatformTransactionManager> transactionManagers;
  private final TaskExecutor executor;
  private final AtomicBoolean localWorkerBusy = new AtomicBoolean();
  private final UUID workerId = UUID.randomUUID();

  public AiCommandService(
      RiskStore store,
      ObjectMapper json,
      AiTrainingService training,
      AiTrainingEligibilityService eligibility,
      AiModelService models,
      AiAssessmentService assessments,
      ObjectProvider<PlatformTransactionManager> transactionManagers,
      @Qualifier("aiAdminCommandExecutor") TaskExecutor executor) {
    this.store = store;
    this.json = json;
    this.training = training;
    this.eligibility = eligibility;
    this.models = models;
    this.assessments = assessments;
    this.transactionManagers = transactionManagers;
    this.executor = executor;
  }

  public Accepted training(AppUserPrincipal actor, String idempotencyKey) {
    return submit("MANUAL_TRAINING", actor, idempotencyKey, Map.of());
  }

  public EligibilityPreview eligibility(AppUserPrincipal actor) {
    AiTrainingEligibilityService.Preview preview = eligibility.preview(Instant.now());
    var result = preview.result();
    var configuration = result.configuration();
    int requiredExamples = configuration == null ? 150 : configuration.minimumSelectedExamples();
    int minimumPerClass = configuration == null ? 10 : configuration.minimumExamplesPerClass();
    EligibilityPreview response = new EligibilityPreview(
        result.eligible(), requiredExamples, result.matureCount(), result.trainingCount(),
        result.evaluationCount(), classes(result.distribution(), minimumPerClass * 2),
        classes(preview.trainingDistribution(), minimumPerClass),
        classes(preview.evaluationDistribution(), minimumPerClass), preview.blockers(), result.reason());
    store.db().update(
        "insert into ai_audit_event(event_type,severity,actor_id,status,details)"
            + " values ('TRAINING_ELIGIBILITY_PREVIEWED','INFO',?,'COMPLETED',?::jsonb)",
        actor.id(), store.json(Map.of("eligible", result.eligible(), "blockers", preview.blockers(),
            "availableExamples", result.matureCount(), "uncoveredSnapshots", preview.uncoveredSnapshotCount())));
    return response;
  }

  public Accepted activate(
      UUID modelId, String reason, AppUserPrincipal actor, String idempotencyKey) {
    models.validateManualTarget(modelId);
    return submit("MODEL_ACTIVATION", actor, idempotencyKey,
        Map.of("modelId", modelId.toString(), "reason", reason.trim()));
  }

  public Accepted rollback(String reason, AppUserPrincipal actor, String idempotencyKey) {
    models.validateRollbackTarget();
    return submit("MODEL_ROLLBACK", actor, idempotencyKey, Map.of("reason", reason.trim()));
  }

  public Accepted refresh(AppUserPrincipal actor, String idempotencyKey) {
    return submit("ASSESSMENT_REFRESH", actor, idempotencyKey,
        Map.of("source", "MANUAL_ADMIN_REFRESH"));
  }

  public Accepted retry(
      String scope, String reason, AppUserPrincipal actor, String idempotencyKey) {
    return submit("QUEUE_RETRY", actor, idempotencyKey,
        Map.of("scope", scope, "reason", reason.trim()));
  }

  private Accepted submit(
      String type, AppUserPrincipal actor, String idempotencyKey, Map<String, ?> payload) {
    String key = validateKey(idempotencyKey);
    UUID requested = UUID.randomUUID();
    return Objects.requireNonNull(new TransactionTemplate(transactionManagers.getObject()).execute(tx -> {
      int inserted = store.db().update(
          "insert into ai_job_execution(id,job_type,status,trigger_type,actor_id,schedule_key,"
              + "idempotency_key,command_payload) values (?,?,'QUEUED','MANUAL',?,?,?,?::jsonb)"
              + " on conflict do nothing",
          requested, type, actor.id(), "MANUAL:" + requested, key, store.json(payload));
      if (inserted == 0) {
        Map<String, Object> existing = store.db().queryForMap(
            "select id,status from ai_job_execution where actor_id=? and idempotency_key=?",
            actor.id(), key);
        return new Accepted((UUID) existing.get("id"), Objects.toString(existing.get("status")), true);
      }
      store.db().update(
          "insert into ai_audit_event(event_type,severity,actor_id,correlation_id,job_id,status,details)"
              + " values ('ADMIN_COMMAND_SUBMITTED','INFO',?,?,?,'QUEUED',?::jsonb)",
          actor.id(), requested.toString(), requested,
          store.json(Map.of("commandType", type, "payload", payload)));
      return new Accepted(requested, "QUEUED", false);
    }));
  }

  @EventListener(ApplicationReadyEvent.class)
  public void recoverInterruptedCommands() {
    store.db().update(
        "with abandoned as (update ai_job_execution set status='ABANDONED',completed_at=now(),"
            + "outcome='Prekinuta administrativna komanda nije automatski ponovljena.',"
            + "error_message='Aplikacija je zaustavljena tokom izvršavanja.'"
            + " where status='RUNNING' and job_type in (?,?,?,?,?)"
            + " returning id,actor_id,job_type)"
            + " insert into ai_audit_event(event_type,severity,actor_id,correlation_id,job_id,status,details)"
            + " select 'ADMIN_COMMAND_FINISHED','WARN',actor_id,id::text,id,'ABANDONED',"
            + "jsonb_build_object('commandType',job_type,'reason','APPLICATION_RESTART') from abandoned",
        COMMAND_TYPES.toArray());
  }

  @Scheduled(fixedDelayString = "${ai.admin.dispatch-delay-ms:1000}")
  public void dispatch() {
    if (!localWorkerBusy.compareAndSet(false, true)) return;
    Command command;
    try {
      command = claim();
      if (command == null) {
        localWorkerBusy.set(false);
        return;
      }
      executor.execute(() -> {
        try { execute(command); }
        finally { localWorkerBusy.set(false); }
      });
    } catch (RuntimeException error) {
      localWorkerBusy.set(false);
      throw error;
    }
  }

  private Command claim() {
    return new TransactionTemplate(transactionManagers.getObject()).execute(tx -> {
      var rows = store.db().queryForList(
          "select id,job_type,actor_id,command_payload from ai_job_execution"
              + " where status='QUEUED' and job_type in (?,?,?,?,?)"
              + " order by started_at,id for update skip locked limit 1",
          COMMAND_TYPES.toArray());
      if (rows.isEmpty()) return null;
      Map<String, Object> row = rows.getFirst();
      UUID id = (UUID) row.get("id");
      if (store.db().update(
          "update ai_job_execution set status='RUNNING',owner_id=?,heartbeat_at=now()"
              + " where id=? and status='QUEUED'", workerId, id) != 1) return null;
      return new Command(id, Objects.toString(row.get("job_type")),
          row.get("actor_id") == null ? null : ((Number) row.get("actor_id")).longValue(),
          object(row.get("command_payload")));
    });
  }

  private void execute(Command command) {
    long started = System.nanoTime();
    try {
      switch (command.type()) {
        case "MANUAL_TRAINING" -> runTraining(command);
        case "MODEL_ACTIVATION" -> runActivation(command);
        case "MODEL_ROLLBACK" -> runRollback(command);
        case "ASSESSMENT_REFRESH" -> runRefresh(command);
        case "QUEUE_RETRY" -> runRetry(command);
        default -> throw new IllegalStateException("Unsupported AI command type");
      }
      auditCompletion(command, "COMPLETED", null, started);
    } catch (SkippedCommand skipped) {
      finish(command.id(), "SKIPPED", skipped.getMessage(), skipped.details(), null);
      auditCompletion(command, "SKIPPED", null, started);
    } catch (AlreadyFinishedCommand error) {
      auditCompletion(command, "FAILED", error.getMessage(), started);
    } catch (Exception error) {
      String message = safe(error);
      finish(command.id(), "FAILED", "Administrativna komanda nije uspela.", null, message);
      auditCompletion(command, "FAILED", message, started);
    }
  }

  private void runTraining(Command command) {
    var result = training.checkAndTrain("MANUAL:" + command.id(), command.id());
    var children = store.db().queryForList(
        "select id,job_type,status,outcome,details,error_message,dataset_fingerprint"
            + " from ai_job_execution where parent_job_id=? order by started_at,id", command.id());
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("eligibility", Map.of(
        "eligible", result.eligible(), "reason", result.reason(),
        "mature", result.matureCount(), "training", result.trainingCount(),
        "evaluation", result.evaluationCount(), "distribution", result.distribution()));
    details.put("executions", children);
    if (!result.eligible()) throw new SkippedCommand(result.reason(), details);
    Optional<Map<String, Object>> trainingJob = children.stream()
        .filter(row -> "TRAINING".equals(row.get("job_type"))).findFirst();
    if (trainingJob.isEmpty())
      throw new SkippedCommand("Drugi proces obuke je već u toku.", details);
    if ("FAILED".equals(trainingJob.get().get("status")))
      throw new IllegalStateException(Objects.toString(trainingJob.get().get("error_message"), "Obuka nije uspela."));
    finish(command.id(), "COMPLETED",
        Objects.toString(trainingJob.get().get("outcome"), "Obuka je završena."), details, null);
  }

  private void runActivation(Command command) {
    UUID modelId = UUID.fromString(string(command.payload(), "modelId"));
    var result = models.activateManual(modelId, command.actorId(), string(command.payload(), "reason"), command.id());
    finish(command.id(), "COMPLETED", "Model " + result.modelVersion() + " je aktiviran.",
        Map.of("modelId", result.modelId(), "previousModelId", Objects.toString(result.previousModelId(), ""),
            "refreshJobId", result.refreshJobId(), "actionType", result.actionType()), null);
  }

  private void runRollback(Command command) {
    var result = models.rollback(command.actorId(), string(command.payload(), "reason"), command.id());
    finish(command.id(), "COMPLETED", "Prethodni model " + result.modelVersion() + " je vraćen.",
        Map.of("modelId", result.modelId(), "previousModelId", Objects.toString(result.previousModelId(), ""),
            "refreshJobId", result.refreshJobId(), "actionType", result.actionType()), null);
  }

  private void runRefresh(Command command) {
    Long total = store.db().queryForObject("select count(*) from customer", Long.class);
    long totalCount = total == null ? 0 : total;
    store.db().update("update ai_job_execution set progress_total=?,heartbeat_at=now() where id=?",
        totalCount, command.id());
    UUID required = optionalUuid(command.payload().get("requiredModelId"));
    String source = Objects.toString(command.payload().get("source"), "MANUAL_ADMIN_REFRESH");
    var result = assessments.refreshAll(Instant.now(), false, source, required,
        (attempted, succeeded, failed) -> {
          if (attempted == totalCount || attempted % 50 == 0)
            store.db().update(
                "update ai_job_execution set progress_current=?,heartbeat_at=now(),details=? where id=?",
                attempted, store.json(Map.of("succeeded", succeeded, "failed", failed)), command.id());
        });
    Map<String, Object> details = Map.of("attempted", result.attempted(),
        "succeeded", result.succeeded(), "failed", result.failed(), "snapshots", false);
    finish(command.id(), result.failed() == 0 ? "COMPLETED" : "FAILED",
        "Osvežavanje procena: " + result.succeeded() + " uspešno, " + result.failed() + " neuspešno.",
        details, result.failed() == 0 ? null : "Pojedine procene su prebačene u red za ponovni pokušaj.");
    if (result.failed() > 0)
      throw new AlreadyFinishedCommand("Pojedine procene nisu uspešno osvežene.");
  }

  private void runRetry(Command command) {
    String scope = string(command.payload(), "scope");
    String reason = string(command.payload(), "reason");
    Map<String, Integer> counts = Objects.requireNonNull(
        new TransactionTemplate(transactionManagers.getObject()).execute(tx -> {
          int outbox = Set.of("OUTBOX", "ALL").contains(scope) ? resetOutbox() : 0;
          int assessment = Set.of("ASSESSMENT", "ALL").contains(scope) ? resetAssessments() : 0;
          store.db().update(
              "insert into ai_audit_event(event_type,severity,actor_id,correlation_id,job_id,status,details)"
                  + " values ('FAILED_QUEUE_ITEMS_RETRIED','INFO',?,?,?,'COMPLETED',?::jsonb)",
              command.actorId(), command.id().toString(), command.id(),
              store.json(Map.of("scope", scope, "reason", reason, "outbox", outbox,
                  "assessment", assessment, "attemptPolicy", "reset to 0; maximum 3 manual resets")));
          return Map.of("outbox", outbox, "assessment", assessment);
        }));
    finish(command.id(), "COMPLETED",
        "Ponovljeno: " + counts.get("outbox") + " outbox i " + counts.get("assessment") + " procena.",
        counts, null);
  }

  private int resetOutbox() {
    return store.db().update(
        "with selected as (select id from ai_outbox_event where status='FAILED'"
            + " and manual_retry_count<3 order by id for update skip locked limit 1000)"
            + " update ai_outbox_event q set status='PENDING',attempts=0,manual_retry_count=q.manual_retry_count+1,"
            + "available_at=now(),locked_until=null,completed_at=null,last_error=null from selected"
            + " where q.id=selected.id");
  }

  private int resetAssessments() {
    return store.db().update(
        "with selected as (select customer_id from ai_assessment_work where status='FAILED'"
            + " and manual_retry_count<3 order by customer_id for update skip locked limit 1000)"
            + " update ai_assessment_work q set status='PENDING',attempts=0,manual_retry_count=q.manual_retry_count+1,"
            + "available_at=now(),locked_until=null,completed_at=null,last_error=null,updated_at=now()"
            + " from selected where q.customer_id=selected.customer_id");
  }

  private void finish(
      UUID id, String status, String outcome, Object details, String error) {
    store.db().update(
        "update ai_job_execution set status=?,completed_at=now(),heartbeat_at=now(),"
            + "outcome=?,details=?,error_message=? where id=? and status='RUNNING'",
        status, outcome, details == null ? null : store.json(details), error, id);
  }

  private void auditCompletion(Command command, String status, String error, long started) {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("commandType", command.type());
    if (error != null) details.put("error", error);
    store.db().update(
        "insert into ai_audit_event(event_type,severity,actor_id,correlation_id,job_id,status,duration_ms,details)"
            + " values ('ADMIN_COMMAND_FINISHED',?,?,?, ?,?,?,?::jsonb)",
        "FAILED".equals(status) ? "ERROR" : "INFO", command.actorId(), command.id().toString(),
        command.id(), status, (System.nanoTime() - started) / 1_000_000, store.json(details));
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> object(Object value) {
    if (value == null) return Map.of();
    try { return json.readValue(value.toString(), Map.class); }
    catch (RuntimeException error) { throw new IllegalStateException("Invalid command payload", error); }
  }

  private static List<ClassReadiness> classes(int[] values, int required) {
    String[] labels = {"LOW", "MEDIUM", "HIGH"};
    List<ClassReadiness> result = new ArrayList<>();
    for (int index = 0; index < 3; index++) {
      int available = values == null || values.length <= index ? 0 : values[index];
      result.add(new ClassReadiness(labels[index], available, required,
          Math.max(0, required - available)));
    }
    return List.copyOf(result);
  }

  private static String validateKey(String value) {
    if (value == null || value.isBlank() || value.length() < 8 || value.length() > 120
        || !value.matches("[A-Za-z0-9._:-]+"))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Idempotency-Key mora imati 8-120 bezbednih znakova.");
    return value;
  }

  private static String string(Map<String, Object> payload, String key) {
    String value = Objects.toString(payload.get(key), "").trim();
    if (value.isEmpty()) throw new IllegalStateException("Missing command field: " + key);
    return value;
  }

  private static UUID optionalUuid(Object value) {
    return value == null || value.toString().isBlank() ? null : UUID.fromString(value.toString());
  }

  private record Command(UUID id, String type, Long actorId, Map<String, Object> payload) {}
  private static final class SkippedCommand extends RuntimeException {
    private final Object details;
    SkippedCommand(String message, Object details) { super(message); this.details = details; }
    Object details() { return details; }
  }
  private static final class AlreadyFinishedCommand extends RuntimeException {
    AlreadyFinishedCommand(String message) { super(message); }
  }
}
