package com.ognjen.diplomski.ai.lifecycle.scheduling;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.lifecycle.capture.AiCaptureService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.service.*;
import java.time.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

class AiLifecycleSchedulerTests {
  @Test
  void registersExactlyOneDynamicTriggerForEachAutomaticOperation() {
    ScheduledTaskRegistrar registrar = mock(ScheduledTaskRegistrar.class);
    var scheduler = legacyScheduler();

    scheduler.configureTasks(registrar);

    verify(registrar, times(3)).addTriggerTask(any(Runnable.class),
        any(org.springframework.scheduling.Trigger.class));
  }

  @Test
  void startupRecoversWorkAndRecordsMissedSlotWithoutStartingTraining() {
    AiCaptureService capture = mock(AiCaptureService.class);
    AiAssessmentService assessments = mock(AiAssessmentService.class);
    AiTrainingService training = mock(AiTrainingService.class);
    AiOperationalStatusService health = mock(AiOperationalStatusService.class);
    var scheduler = new AiLifecycleScheduler(capture, assessments, training, health,
        "Europe/Belgrade");

    scheduler.recover();

    verify(training).recoverAbandonedWork();
    verify(capture).recoverExpiredEvents();
    verify(capture).reconcileAndProcess();
    verify(training).recordMissedSchedule(startsWith("WEEKLY_TRAINING:"), any());
    verify(training, never()).checkAndTrain(anyString());
  }

  @Test
  void pauseKeepsHeartbeatAndRecordsSkippedWorkWithoutCallingCapture() {
    AiCaptureService capture = mock(AiCaptureService.class);
    AiAssessmentService assessments = mock(AiAssessmentService.class);
    AiTrainingService training = mock(AiTrainingService.class);
    AiOperationalStatusService health = mock(AiOperationalStatusService.class);
    AiSettingService settings = mock(AiSettingService.class);
    RiskStore store = mock(RiskStore.class);
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    when(store.json(any())).thenReturn("{}");
    when(db.update(startsWith("insert into ai_job_execution"), any(Object[].class)))
        .thenReturn(1);
    when(settings.snapshot()).thenReturn(configuration(true, false, false));
    var scheduler = new AiLifecycleScheduler(capture, assessments, training, health, settings,
        store, "Europe/Belgrade");

    scheduler.captureAndReconcile();

    verify(health).heartbeat();
    verifyNoInteractions(capture);
    verify(db).update(startsWith("insert into ai_job_execution"), any(Object[].class));
    verify(db).update(contains("AUTOMATIC_AI_WORK_PAUSED"), any(Object[].class));
  }

  @Test
  void startupRecoversMissedDailySnapshotWithAStableScheduleKey() {
    AiCaptureService capture = mock(AiCaptureService.class);
    AiAssessmentService assessments = mock(AiAssessmentService.class);
    AiTrainingService training = mock(AiTrainingService.class);
    AiOperationalStatusService health = mock(AiOperationalStatusService.class);
    AiSettingService settings = mock(AiSettingService.class);
    RiskStore store = mock(RiskStore.class);
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    when(settings.snapshot()).thenReturn(configuration(false, false, false));
    when(db.query(contains("last_snapshot_at"),
        any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenReturn(null);
    var scheduler = new AiLifecycleScheduler(capture, assessments, training, health, settings,
        store, "Europe/Belgrade");

    scheduler.recover();

    verify(assessments).maintainDailySnapshots(any(Instant.class),
        startsWith("DAILY_SNAPSHOT:"));
  }

  @Test
  void startupDoesNotRepeatACompletedDailySnapshotSlot() {
    AiCaptureService capture = mock(AiCaptureService.class);
    AiAssessmentService assessments = mock(AiAssessmentService.class);
    AiTrainingService training = mock(AiTrainingService.class);
    AiOperationalStatusService health = mock(AiOperationalStatusService.class);
    AiSettingService settings = mock(AiSettingService.class);
    RiskStore store = mock(RiskStore.class);
    JdbcTemplate db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    when(settings.snapshot()).thenReturn(configuration(false, false, false));
    when(db.query(contains("last_snapshot_at"),
        any(org.springframework.jdbc.core.ResultSetExtractor.class)))
        .thenReturn(Instant.now().plus(Duration.ofDays(1)));
    var scheduler = new AiLifecycleScheduler(capture, assessments, training, health, settings,
        store, "Europe/Belgrade");

    scheduler.recover();

    verify(assessments, never()).maintainDailySnapshots(any(), anyString());
  }

  @Test
  void previousCronSlotUsesConfiguredZoneAcrossDaylightSavingTime() {
    ZoneId zone = ZoneId.of("Europe/Belgrade");
    Instant afterDstJump = Instant.parse("2026-03-29T04:00:00Z");

    ZonedDateTime slot = AiLifecycleScheduler.mostRecentSlot(
        afterDstJump, "0 15 2 * * *", zone);

    assertNotNull(slot);
    assertEquals(zone, slot.getZone());
    assertFalse(slot.toInstant().isAfter(afterDstJump));
  }

  private static AiLifecycleScheduler legacyScheduler() {
    return new AiLifecycleScheduler(mock(AiCaptureService.class), mock(AiAssessmentService.class),
        mock(AiTrainingService.class), mock(AiOperationalStatusService.class), "Europe/Belgrade");
  }

  private static AiEffectiveConfiguration configuration(
      boolean allPaused, boolean snapshotsPaused, boolean trainingPaused) {
    return new AiEffectiveConfiguration(Instant.now(), 50_000, 500_000, Duration.ofDays(365),
        150, 90, 30, 10, 0.7, 60, 0.02, 0.4, 0.02, 0.05, "GINI", 5, 16, 10,
        90, 3, Duration.ofHours(36), 100, 500, 3, Duration.ofHours(1),
        "0 15 2 * * *", "0 0 3 * * SUN", ZoneId.of("Europe/Belgrade"),
        Duration.ofMinutes(1), trainingPaused, snapshotsPaused, allPaused, Map.of());
  }
}
