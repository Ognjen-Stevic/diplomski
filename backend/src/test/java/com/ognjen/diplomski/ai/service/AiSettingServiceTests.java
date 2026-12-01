package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.api.admin.AiSettingDtos.UpdateRequest;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;

class AiSettingServiceTests {
  private JdbcTemplate db;
  private AiSettingService service;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    RiskStore store = mock(RiskStore.class);
    db = mock(JdbcTemplate.class);
    when(store.db()).thenReturn(db);
    when(store.json(any())).thenReturn("[]");
    when(db.queryForList("select setting_key,setting_value from ai_setting"))
        .thenReturn(List.of());
    ObjectProvider<PlatformTransactionManager> providers = mock(ObjectProvider.class);
    PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    when(providers.getObject()).thenReturn(transactions);
    when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    Environment environment = mock(Environment.class);
    when(environment.getProperty(anyString(), anyString()))
        .thenAnswer(call -> call.getArgument(1));
    when(environment.getProperty(eq("ai.lifecycle.capture-delay-ms"), eq(Long.class), anyLong()))
        .thenAnswer(call -> call.getArgument(2));
    service = new AiSettingService(store, providers, environment);
  }

  @Test
  void defaultsPreserveExistingAlgorithmAndSchedulingBehavior() {
    var configuration = service.snapshot();

    assertEquals(50_000, configuration.maximumSnapshots());
    assertEquals(500_000, configuration.maximumObservations());
    assertEquals(150, configuration.minimumSelectedExamples());
    assertEquals(0.7, configuration.chronologicalSplitRatio());
    assertEquals(60, configuration.outcomeMaturityDays());
    assertEquals("GINI", configuration.splitRule());
    assertEquals(5, configuration.treeMaximumDepth());
    assertEquals("0 0 3 * * SUN", configuration.trainingCron());
    assertFalse(configuration.automaticProcessingPaused());
  }

  @Test
  void unsafeZeroRecallAndInvalidCronReturnBadRequestBeforeDatabaseMutation() {
    ResponseStatusException recall = assertThrows(ResponseStatusException.class,
        () -> service.update("gates.baseline.minimum-recall",
            new UpdateRequest("0", "unsafe", 0L), actor()));
    ResponseStatusException cron = assertThrows(ResponseStatusException.class,
        () -> service.update("schedule.training-cron",
            new UpdateRequest("not a cron", "unsafe", 0L), actor()));

    assertEquals(HttpStatus.BAD_REQUEST, recall.getStatusCode());
    assertEquals(HttpStatus.BAD_REQUEST, cron.getStatusCode());
    verify(db, never()).queryForMap(contains("for update"), any());
  }

  @Test
  void contradictorySampleMinimumsAreRejectedAtomically() {
    when(db.queryForMap(contains("for update"), eq("training.minimum-selected-examples")))
        .thenReturn(Map.of("setting_value", "150", "version", 0L));

    ResponseStatusException error = assertThrows(ResponseStatusException.class,
        () -> service.update("training.minimum-selected-examples",
            new UpdateRequest("100", "test", 0L), actor()));

    assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    verify(db, never()).update(startsWith("update ai_setting set"), any(Object[].class));
    verify(db, never()).update(contains("AI_SETTING_CHANGED"), any(Object[].class));
  }

  private static AppUserPrincipal actor() {
    return new AppUserPrincipal(7L, "ceo@example.test", "unused", "Ceo", "User", true,
        List.of());
  }
}
