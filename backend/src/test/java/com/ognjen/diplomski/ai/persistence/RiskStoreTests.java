package com.ognjen.diplomski.ai.persistence;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ognjen.diplomski.security.AppUserPrincipal;
import java.sql.ResultSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

class RiskStoreTests {

  @Test
  void cachesOnlySuccessfulSchemaValidation() {
    @SuppressWarnings("unchecked")
    ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(provider.getIfAvailable()).thenReturn(jdbc);
    when(jdbc.queryForObject("select to_regclass('ai_model') is not null", Boolean.class))
        .thenReturn(true);
    RiskStore store = new RiskStore(provider, mock(ObjectMapper.class));

    assertSame(jdbc, store.db());
    assertSame(jdbc, store.db());

    verify(jdbc).queryForObject("select to_regclass('ai_model') is not null", Boolean.class);
  }

  @Test
  void unavailableSchemaIsRecheckedAndKeepsExistingServiceUnavailableBehavior() {
    @SuppressWarnings("unchecked")
    ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(provider.getIfAvailable()).thenReturn(jdbc);
    when(jdbc.queryForObject("select to_regclass('ai_model') is not null", Boolean.class))
        .thenReturn(false, true);
    RiskStore store = new RiskStore(provider, mock(ObjectMapper.class));

    assertThrows(ResponseStatusException.class, store::db);
    assertSame(jdbc, store.db());
  }

  @Test
  void historyAppliesScopeBeforeBoundedDeterministicPagination() throws Exception {
    @SuppressWarnings("unchecked")
    ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    ResultSet countRow = mock(ResultSet.class);
    when(provider.getIfAvailable()).thenReturn(jdbc);
    when(jdbc.queryForObject("select to_regclass('ai_model') is not null", Boolean.class))
        .thenReturn(true);
    when(countRow.getObject("customer_id")).thenReturn(91L);
    when(countRow.getLong("total")).thenReturn(45L);
    when(jdbc.queryForObject(contains("count(h.at)"), any(RowMapper.class), any(Object[].class)))
        .thenAnswer(
            invocation -> {
              RowMapper<?> rowMapper = invocation.getArgument(1);
              return rowMapper.mapRow(countRow, 0);
            });
    when(jdbc.query(contains("with scoped_history"), any(RowMapper.class), any(Object[].class)))
        .thenReturn(List.of());
    RiskStore store = new RiskStore(provider, mock(ObjectMapper.class));

    var page = store.history(principal(7L, "MANAGER"), 91L, 2, 20);

    assertEquals(45, page.total());
    assertEquals(2, page.page());
    assertEquals(20, page.size());
    verify(jdbc)
        .queryForObject(
            argThat(sql -> sql.contains("u.manager_id=?") && sql.contains("and c.id=?")),
            any(RowMapper.class),
            any(Object[].class));
    verify(jdbc)
        .query(
            argThat(
                sql ->
                    sql.contains("lag(h.model_version) over(order by h.at)")
                        && sql.contains("order by history.at desc limit ? offset ?")
                        && sql.contains("u.manager_id=?")
                        && sql.contains("model.version=history.model_id")
                        && !sql.contains("current_model")),
            any(RowMapper.class),
            any(Object[].class));
    assertTrue(page.content().isEmpty());
  }

  private static AppUserPrincipal principal(long id, String role) {
    return new AppUserPrincipal(
        id,
        "user@example.test",
        "hash",
        "Test",
        "User",
        true,
        List.of(new SimpleGrantedAuthority("ROLE_" + role)));
  }
}
