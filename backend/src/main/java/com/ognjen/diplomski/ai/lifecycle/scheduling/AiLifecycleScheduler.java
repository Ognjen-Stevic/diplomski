package com.ognjen.diplomski.ai.lifecycle.scheduling;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.lifecycle.capture.AiCaptureService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.service.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/** Runtime-configurable scheduling with persistent pause state and database-coordinated work. */
@Component
@ConditionalOnProperty(name = "ai.lifecycle.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class AiLifecycleScheduler implements SchedulingConfigurer {
  private final AiCaptureService capture;
  private final AiAssessmentService assessments;
  private final AiTrainingService training;
  private final AiOperationalStatusService health;
  private final AiSettingService settings;
  private final RiskStore store;
  private final ZoneId legacyTimeZone;

  @Autowired
  public AiLifecycleScheduler(
      AiCaptureService capture, AiAssessmentService assessments, AiTrainingService training,
      AiOperationalStatusService health, AiSettingService settings, RiskStore store,
      @Value("${app.ai.time-zone:Europe/Belgrade}") String timeZone) {
    this.capture = capture;
    this.assessments = assessments;
    this.training = training;
    this.health = health;
    this.settings = settings;
    this.store = store;
    this.legacyTimeZone = ZoneId.of(timeZone);
  }

  /** Retained for scheduler unit tests that do not initialize the Phase 5 schema. */
  public AiLifecycleScheduler(
      AiCaptureService capture, AiAssessmentService assessments, AiTrainingService training,
      AiOperationalStatusService health, String timeZone) {
    this.capture = capture;
    this.assessments = assessments;
    this.training = training;
    this.health = health;
    this.settings = null;
    this.store = null;
    this.legacyTimeZone = ZoneId.of(timeZone);
  }

  @Override
  public void configureTasks(ScheduledTaskRegistrar registrar) {
    registrar.addTriggerTask(this::captureAndReconcile, captureTrigger());
    registrar.addTriggerTask(this::checkTrainingEligibility,
        cronTrigger(true));
    registrar.addTriggerTask(this::maintainDailySnapshots,
        cronTrigger(false));
  }

  private Trigger captureTrigger() {
    return context -> {
      Duration interval = configuration().captureInterval();
      Instant base = context.lastCompletion() == null ? Instant.now() : context.lastCompletion();
      return base.plus(interval);
    };
  }

  private Trigger cronTrigger(boolean trainingSchedule) {
    return context -> {
      AiEffectiveConfiguration configuration = configuration();
      String cron = trainingSchedule ? configuration.trainingCron() : configuration.snapshotCron();
      return new CronTrigger(cron, configuration.timeZone()).nextExecution(context);
    };
  }

  @EventListener(ApplicationReadyEvent.class)
  public void recover() {
    try {
      AiEffectiveConfiguration configuration = configuration();
      health.heartbeat();
      training.recoverAbandonedWork();
      capture.recoverExpiredEvents();
      if (!configuration.automaticProcessingPaused()) capture.reconcileAndProcess();
      else recordSkipped("CAPTURE", null, "Automatska obrada je pauzirana.");
      Instant now = Instant.now();
      recoverMissedSnapshot(now, configuration);
      ZonedDateTime missed = mostRecentSlot(now, configuration.trainingCron(),
          configuration.timeZone());
      if (missed != null) training.recordMissedSchedule(scheduleKey(missed), missed.toInstant());
    } catch (Exception error) {
      LoggerFactory.getLogger(AiLifecycleScheduler.class)
          .error("AI startup recovery will be retried by scheduled maintenance", error);
    }
  }

  public void captureAndReconcile() {
    health.heartbeat();
    AiEffectiveConfiguration configuration = configuration();
    if (configuration.automaticProcessingPaused()) {
      recordSkipped("CAPTURE", null, "Automatska obrada je pauzirana.");
      return;
    }
    capture.reconcileAndProcess();
  }

  public void checkTrainingEligibility() {
    health.heartbeat();
    AiEffectiveConfiguration configuration = configuration();
    ZonedDateTime slot = Instant.now().atZone(configuration.timeZone());
    String scheduleKey = scheduleKey(slot);
    if (configuration.automaticProcessingPaused() || configuration.automaticTrainingPaused()) {
      recordSkipped("ELIGIBILITY", scheduleKey, "Automatski trening je pauziran.");
      return;
    }
    training.checkAndTrain(scheduleKey);
  }

  public void maintainDailySnapshots() {
    try {
      health.heartbeat();
      AiEffectiveConfiguration configuration = configuration();
      Instant now = Instant.now();
      ZonedDateTime slot = mostRecentSlot(now, configuration.snapshotCron(),
          configuration.timeZone());
      String scheduleKey = slot == null ? null : snapshotScheduleKey(slot);
      if (configuration.automaticProcessingPaused() || configuration.snapshotsPaused()) {
        recordSkipped("SNAPSHOT", scheduleKey,
            "Automatski snapshot-i su pauzirani; buduća pokrivenost treninga može biti nepotpuna.");
        return;
      }
      assessments.maintainDailySnapshots(now, scheduleKey);
    } catch (Exception error) {
      LoggerFactory.getLogger(AiLifecycleScheduler.class)
          .error("Daily AI snapshot maintenance failed", error);
    }
  }

  private void recoverMissedSnapshot(Instant now, AiEffectiveConfiguration configuration) {
    if (store == null) return;
    ZonedDateTime slot = mostRecentSlot(now, configuration.snapshotCron(),
        configuration.timeZone());
    if (slot == null) return;
    Instant lastSnapshot = store.db().query(
        "select last_snapshot_at from ai_system_state where singleton",
        rows -> rows.next() && rows.getTimestamp(1) != null
            ? rows.getTimestamp(1).toInstant() : null);
    if (lastSnapshot != null && !lastSnapshot.isBefore(slot.toInstant())) return;
    String key = snapshotScheduleKey(slot);
    if (configuration.automaticProcessingPaused() || configuration.snapshotsPaused()) {
      recordSkipped("SNAPSHOT", key,
          "Propušteni dnevni snapshot nije nadoknađen jer su automatski snapshot-i pauzirani.");
      return;
    }
    assessments.maintainDailySnapshots(now, key);
  }

  private void recordSkipped(String type, String scheduleKey, String outcome) {
    if (store == null) return;
    UUID id = UUID.randomUUID();
    int inserted = store.db().update(
        "insert into ai_job_execution(id,job_type,status,schedule_key,completed_at,outcome,trigger_type)"
            + " values (?,?,'SKIPPED',?,now(),?,'AUTOMATIC') on conflict do nothing",
        id, type, scheduleKey, outcome);
    if (inserted == 0) return;
    store.db().update(
        "insert into ai_audit_event(event_type,severity,correlation_id,job_id,status,details)"
            + " values ('AUTOMATIC_AI_WORK_PAUSED','WARN',?,?,'SKIPPED',?::jsonb)",
        id.toString(), id, store.json(Map.of("jobType", type, "reason", outcome)));
  }

  private AiEffectiveConfiguration configuration() {
    if (settings != null) return settings.snapshot();
    return new AiEffectiveConfiguration(Instant.now(), 50_000, 500_000, Duration.ofDays(365),
        150, 90, 30, 10, 0.7, 60, 0.02, 0.4, 0.02, 0.05, "GINI", 5, 16, 10,
        90, 3, Duration.ofHours(36), 100, 500, 3, Duration.ofHours(1),
        "0 15 2 * * *", "0 0 3 * * SUN", legacyTimeZone, Duration.ofMinutes(1),
        false, false, false, Map.of());
  }

  static ZonedDateTime mostRecentSlot(Instant now, String cron, ZoneId zone) {
    CronExpression expression = CronExpression.parse(cron);
    ZonedDateTime cursor = now.minus(Duration.ofDays(370)).atZone(zone);
    ZonedDateTime latest = null;
    for (int count = 0; count < 100_000; count++) {
      ZonedDateTime next = expression.next(cursor);
      if (next == null || next.toInstant().isAfter(now)) break;
      latest = next;
      cursor = next;
    }
    return latest;
  }

  private static String scheduleKey(ZonedDateTime slot) {
    return "WEEKLY_TRAINING:" + slot.toLocalDate();
  }

  private static String snapshotScheduleKey(ZonedDateTime slot) {
    return "DAILY_SNAPSHOT:" + slot.toLocalDate();
  }
}
