package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.api.admin.AiAdminDtos.Issue;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.ObjectMapper;

class AiAdminServiceTests {
  private RiskStore store;
  private JdbcTemplate db;
  private AiAdminService service;

  @BeforeEach
  void setUp() {
    store = mock(RiskStore.class);
    db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    service = new AiAdminService(store, new ObjectMapper(), Clock.fixed(Instant.parse("2026-11-25T12:00:00Z"), ZoneOffset.UTC), true, 60_000, "0 15 2 * * *", "0 0 3 * * SUN", ZoneId.of("Europe/Belgrade"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void statusExplainsMissingModelStaleHeartbeatQueuesAndCapacity() {
    Map<String,Object> state = new HashMap<>();
    state.put("operational_status","DEGRADED");
    state.put("scheduler_heartbeat_at", Timestamp.from(Instant.parse("2026-11-25T11:50:00Z")));
    state.put("eligible_sample_count",123); state.put("new_mature_sample_count",0);
    state.put("eligibility_reason","Nedostaju uslovi za obuku.");
    state.put("eligibility_training_count",85); state.put("eligibility_evaluation_count",38);
    state.put("eligibility_class_distribution","[20,50,53]");
    state.put("eligibility_training_class_distribution","[8,40,37]");
    state.put("eligibility_evaluation_class_distribution","[12,0,26]");
    Map<String,Object> outbox = Map.of("pending",7L,"processing",1L,"failed",2L,"oldest_pending",Timestamp.from(Instant.parse("2026-11-25T10:00:00Z")));
    Map<String,Object> assessments = new HashMap<>(Map.of("pending",0L,"processing",0L,"failed",0L)); assessments.put("oldest_pending",null);
    when(db.queryForMap(anyString())).thenReturn(state,outbox,assessments);
    when(db.queryForList(anyString())).thenReturn(List.of(),List.of());
    when(db.query(anyString(), any(RowMapper.class))).thenReturn(List.of());
    when(db.queryForObject(contains("ai_risk_snapshot"),eq(Long.class))).thenReturn(40_000L);
    when(db.queryForObject(contains("ai_order_observation"),eq(Long.class))).thenReturn(500_000L);

    var result = service.status();

    assertTrue(result.heartbeatStale());
    assertNull(result.activeModel());
    assertTrue(result.operationalExplanation().toLowerCase(Locale.ROOT).contains("ne postoji aktivan"));
    assertEquals(7,result.outbox().pending());
    assertTrue(result.snapshots().warning());
    assertTrue(result.observations().warning());
    assertEquals(123,result.readiness().eligibleSamples());
    assertEquals(List.of(8,40,37),result.readiness().trainingClassDistribution());
    assertTrue(result.readiness().missingPrerequisites().stream().anyMatch(value -> value.contains("2 LOW") && value.contains("trening")));
    assertTrue(result.readiness().missingPrerequisites().stream().anyMatch(value -> value.contains("10 MEDIUM") && value.contains("evaluacionom")));
    assertNotNull(result.nextSnapshotAt());
    assertNotNull(result.nextTrainingAt());
  }

  @Test
  @SuppressWarnings("unchecked")
  void captureJobsAreGroupedAndPagedInPostgresql() {
    when(db.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(3L);
    when(db.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());

    var result = service.jobs(null,null,null,null,1,20,true);

    assertEquals(3,result.totalElements());
    assertEquals(1,result.totalPages());
    assertEquals(1,result.pageNumber());
    verify(db).queryForObject(contains("date_trunc('hour',started_at)"),eq(Long.class),any(Object[].class));
    verify(db).query(contains("limit ? offset ?"),any(RowMapper.class),any(Object[].class));
    verify(db).query(contains("status='MISSED'"),any(RowMapper.class),any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void jobDetailSelectsEveryPhaseFourFieldUsedByItsMapper() {
    UUID id = UUID.randomUUID();
    when(db.query(anyString(), any(RowMapper.class), eq(id))).thenReturn(List.of());

    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> service.job(id));

    verify(db).query(
        contains("trigger_type,actor_id,parent_job_id,progress_current,progress_total,heartbeat_at"),
        any(RowMapper.class), eq(id));
  }

  @Test
  @SuppressWarnings("unchecked")
  void auditFiltersBeforeDeterministicDatabasePagination() {
    when(db.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(41L);
    when(db.query(anyString(),any(RowMapper.class),any(Object[].class))).thenReturn(List.of());

    var result = service.audit(
        "MODEL_PROMOTED",
        Instant.parse("2026-11-01T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"),
        1,
        20);

    assertEquals(41,result.totalElements());
    assertEquals(3,result.totalPages());
    assertEquals(1,result.pageNumber());
    verify(db).queryForObject(contains("event_type=? and occurred_at>=? and occurred_at<?"),eq(Long.class),any(Object[].class));
    verify(db).query(contains("order by occurred_at desc,id desc limit ? offset ?"),any(RowMapper.class),any(Object[].class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void acknowledgementPersistsAuthenticatedActorAndAuditEvent() {
    var actor = mock(AppUserPrincipal.class);
    when(actor.id()).thenReturn(77L);
    var issue = new Issue(19L,"TRAINING","failed",Instant.parse("2026-11-25T10:00:00Z"),Instant.parse("2026-11-25T11:00:00Z"),2,Instant.parse("2026-11-25T12:00:00Z"),77L,null);
    when(db.update(anyString(),any(Object[].class))).thenReturn(1);
    when(db.query(startsWith("select * from ai_system_issue"),any(RowMapper.class),any(Object[].class))).thenReturn(List.of(issue));

    var result = service.acknowledge(19L,actor);

    assertEquals(19L,result.id());
    assertEquals(77L,result.acknowledgedBy());
    verify(db).update(contains("acknowledged_by=coalesce"),eq(77L),eq(19L));
    verify(db).update(contains("AI_ISSUE_ACKNOWLEDGED"),eq(77L),eq(19L));
  }

  @Test
  void statusReturnsHonestDegradedResponseWhenDatabaseIsUnavailable() {
    when(db.queryForMap(anyString()))
        .thenThrow(new DataAccessResourceFailureException("database unavailable"));

    var result = service.status();

    assertEquals("DEGRADED", result.operationalStatus());
    assertTrue(result.heartbeatStale());
    assertTrue(result.operationalExplanation().contains("baz"));
    assertNull(result.activeModel());
    verify(db, never()).update(anyString(), any(Object[].class));
  }
}
