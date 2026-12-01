package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Read-only PostgreSQL syntax/integration check. Flyway is disabled to prevent schema mutation. */
@JdbcTest(properties = "spring.flyway.enabled=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AiOperationalReportPostgresTests {
  @Autowired JdbcTemplate database;

  @Test
  void operationalReportQueriesExecuteAgainstPostgresqlWithoutWrites() {
    RiskStore store = mock(RiskStore.class);
    when(store.db()).thenReturn(database);
    AiOperationalReportService service = new AiOperationalReportService(store);
    Instant to = Instant.now();

    var report = service.report(to.minusSeconds(366L * 24 * 60 * 60), to);
    byte[] json = new ObjectMapper().writeValueAsBytes(report);

    assertNotNull(report.counts());
    assertNotNull(report.riskTrend());
    assertNotNull(report.highRiskTransitions());
    assertTrue(json.length > 0);
  }
}
