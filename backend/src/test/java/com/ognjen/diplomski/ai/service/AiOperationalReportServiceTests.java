package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

class AiOperationalReportServiceTests {
  private JdbcTemplate db;
  private AiOperationalReportService service;

  @BeforeEach
  void setUp() {
    RiskStore store = mock(RiskStore.class);
    db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    service = new AiOperationalReportService(store,
        Clock.fixed(Instant.parse("2026-11-26T12:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  @SuppressWarnings("unchecked")
  void reportUsesBoundedModelSeparatedQueriesAndPersistedCounts() {
    when(db.queryForMap(anyString(), any(Object[].class))).thenReturn(Map.of(
        "processed", 12L, "assessments", 24L, "errors", 1L, "training_attempts", 2L,
        "promoted", 1L, "rejected", 1L, "kept", 0L));
    when(db.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(3L);
    when(db.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

    var result = service.report(Instant.parse("2026-11-01T00:00:00Z"),
        Instant.parse("2026-12-01T00:00:00Z"));

    assertEquals(12, result.counts().processedRequisitions());
    assertEquals(24, result.counts().generatedAssessments());
    assertEquals(3, result.counts().retryAttempts());
    assertTrue(result.intervalSemantics().contains("[from,to)"));
    verify(db).query(contains("group by risk_date,h.model_version"), any(RowMapper.class),
        any(Object[].class));
    verify(db, times(2)).query(contains("limit ?"), any(RowMapper.class), any(Object[].class));
  }

  @Test
  void rejectsMissingReversedAndOversizedPeriods() {
    Instant start = Instant.parse("2026-01-01T00:00:00Z");
    assertThrows(ResponseStatusException.class,
        () -> service.report(null, start));
    assertThrows(ResponseStatusException.class,
        () -> service.report(start, start));
    assertThrows(ResponseStatusException.class,
        () -> service.report(start, Instant.parse("2027-01-03T00:00:00Z")));
    verifyNoInteractions(db);
  }
}
