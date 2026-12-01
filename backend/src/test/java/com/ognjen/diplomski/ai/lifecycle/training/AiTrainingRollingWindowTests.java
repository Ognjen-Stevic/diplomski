package com.ognjen.diplomski.ai.lifecycle.training;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.service.AiSettingService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class AiTrainingRollingWindowTests {
  @Test
  @SuppressWarnings("unchecked")
  void eligibilityUsesBoundedWindowEvenWhenLifetimeHistoryCanExceedOldLimit() {
    RiskStore store = mock(RiskStore.class);
    JdbcTemplate db = mock(JdbcTemplate.class);
    AiSettingService settings = mock(AiSettingService.class);
    when(store.db()).thenReturn(db);
    when(settings.snapshot()).thenReturn(configuration());
    when(db.queryForObject(contains("ai_risk_snapshot where at>=? and at<=?"),
        eq(Long.class), any(Object[].class))).thenReturn(100L);
    when(db.queryForObject(contains("ai_order_observation where created_at>=?"),
        eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(db.query(contains("ai_capture_run where"), any(org.springframework.jdbc.core.RowMapper.class),
        any(Object[].class))).thenReturn(List.of());
    when(store.orders(any(Instant.class), any(Instant.class), eq(500_001))).thenReturn(List.of());
    when(db.query(contains("ai_risk_snapshot where at>=? and at<=?"),
        any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class))).thenReturn(List.of());

    var result = new AiTrainingEligibilityService(store, settings, 3)
        .check(Instant.parse("2026-11-26T12:00:00Z"));

    assertFalse(result.eligible());
    assertTrue(result.reason().contains("150"));
    verify(db, never()).queryForObject(eq("select count(*) from ai_risk_snapshot"), eq(Long.class));
    verify(store, never()).orders(0, Long.MAX_VALUE);
    verify(store).orders(any(Instant.class), any(Instant.class), eq(500_001));
  }

  private static AiEffectiveConfiguration configuration() {
    return new AiEffectiveConfiguration(Instant.parse("2026-11-26T12:00:00Z"),
        50_000, 500_000, Duration.ofDays(365), 150, 90, 30, 10, 0.7, 60, 0.02,
        0.4, 0.02, 0.05, "GINI", 5, 16, 10, 90, 3, Duration.ofHours(36),
        100, 500, 3, Duration.ofHours(1), "0 15 2 * * *", "0 0 3 * * SUN",
        ZoneId.of("Europe/Belgrade"), Duration.ofMinutes(1), false, false, false,
        Map.of("training.rolling-window", "P365D"));
  }
}
