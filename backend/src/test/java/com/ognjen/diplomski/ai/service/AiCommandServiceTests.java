package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.lifecycle.model.AiModelService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingEligibilityService;
import com.ognjen.diplomski.ai.lifecycle.training.AiTrainingService;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

class AiCommandServiceTests {
  private RiskStore store;
  private JdbcTemplate db;
  private AiTrainingService training;
  private AiTrainingEligibilityService eligibility;
  private AiModelService models;
  private AiAssessmentService assessments;
  private AiCommandService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    store = mock(RiskStore.class);
    db = mock(JdbcTemplate.class);
    training = mock(AiTrainingService.class);
    eligibility = mock(AiTrainingEligibilityService.class);
    models = mock(AiModelService.class);
    assessments = mock(AiAssessmentService.class);
    ObjectProvider<PlatformTransactionManager> providers = mock(ObjectProvider.class);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    when(providers.getObject()).thenReturn(transactions);
    when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    when(store.db()).thenReturn(db);
    ObjectMapper json = new ObjectMapper();
    when(store.json(any())).thenAnswer(call -> json.writeValueAsString(call.getArgument(0)));
    service = new AiCommandService(store,json,training,eligibility,models,assessments,providers,Runnable::run);
  }

  @Test
  void submissionDurablyQueuesJobAndAuditBeforeReturning202Payload() {
    when(db.update(contains("insert into ai_job_execution"),any(Object[].class))).thenReturn(1);
    when(db.update(contains("ADMIN_COMMAND_SUBMITTED"),any(Object[].class))).thenReturn(1);

    var accepted = service.training(actor(),"manual-training-123");

    assertEquals("QUEUED",accepted.status());
    assertFalse(accepted.reused());
    verify(db).update(contains("'QUEUED','MANUAL'"),any(Object[].class));
    verify(db).update(contains("ADMIN_COMMAND_SUBMITTED"),any(Object[].class));
    verifyNoInteractions(training);
  }

  @Test
  void duplicateIdempotencyKeyReturnsExistingJobWithoutSecondAudit() {
    UUID existing = UUID.randomUUID();
    when(db.update(contains("insert into ai_job_execution"),any(Object[].class))).thenReturn(0);
    when(db.queryForMap(contains("idempotency_key"),eq(7L),eq("same-command-123")))
        .thenReturn(Map.of("id",existing,"status","RUNNING"));

    var accepted = service.training(actor(),"same-command-123");

    assertEquals(existing,accepted.jobId());
    assertTrue(accepted.reused());
    verify(db,never()).update(contains("ADMIN_COMMAND_SUBMITTED"),any(Object[].class));
  }

  @Test
  void eligibilityPreviewIsReadOnlyAndPersistsActorAudit() {
    var result = new AiTrainingEligibilityService.Result(false,"Nedovoljno podataka",null,
        25,10,5,0,new int[]{10,8,7},null);
    var preview = new AiTrainingEligibilityService.Preview(result,30,25,5,
        new int[]{4,3,3},new int[]{2,2,1},List.of("Nedostaju primeri."));
    when(eligibility.preview(any())).thenReturn(preview);

    var response = service.eligibility(actor());

    assertFalse(response.eligible());
    assertEquals(25,response.availableExamples());
    assertEquals(10,response.trainingClasses().getFirst().required());
    verify(db).update(contains("TRAINING_ELIGIBILITY_PREVIEWED"),eq(7L),any());
    verifyNoInteractions(training,models,assessments);
  }

  @Test
  void failedQueueRetryResetsOnlyBoundedFailedRowsAndFinishesDurableJob() {
    UUID id = UUID.randomUUID();
    when(db.queryForList(contains("for update skip locked"),any(Object[].class))).thenReturn(List.of(
        new HashMap<>(Map.of("id",id,"job_type","QUEUE_RETRY","actor_id",7L,
            "command_payload","{\"scope\":\"ALL\",\"reason\":\"Ručno odobreno\"}"))));
    when(db.update(contains("where id=? and status='QUEUED'"),any(Object[].class))).thenReturn(1);
    when(db.update(startsWith("with selected as (select id from ai_outbox_event"))).thenReturn(2);
    when(db.update(startsWith("with selected as (select customer_id from ai_assessment_work"))).thenReturn(3);

    service.dispatch();

    verify(db,times(2)).update(contains("manual_retry_count=q.manual_retry_count+1"));
    verify(db).update(contains("FAILED_QUEUE_ITEMS_RETRIED"),any(Object[].class));
    verify(db).update(contains("update ai_job_execution set status=?"),
        eq("COMPLETED"),contains("2 outbox"),any(),isNull(),eq(id));
  }

  @Test
  void restartMarksRunningCommandsAbandonedWithoutReplayingThem() {
    service.recoverInterruptedCommands();

    verify(db).update(contains("status='ABANDONED'"),any(Object[].class));
    verify(db).update(contains("'ADMIN_COMMAND_FINISHED','WARN'"),any(Object[].class));
    verifyNoInteractions(training,models,assessments);
  }

  private static AppUserPrincipal actor() {
    return new AppUserPrincipal(7L,"ceo@example.test","unused","Ceo","User",true,List.of());
  }
}
