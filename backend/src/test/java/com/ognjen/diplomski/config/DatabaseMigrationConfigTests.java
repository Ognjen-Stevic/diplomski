package com.ognjen.diplomski.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class DatabaseMigrationConfigTests {

  @Test
  void newAiInstallationStartsFromVersionZero() throws Exception {
    var fixture = fixture(false, false);

    assertEquals(0, DatabaseMigrationConfig.detectLegacyBaseline(fixture.dataSource));
    verify(fixture.connection, never()).createStatement();
  }

  @Test
  void contiguousManualHistoryIsAdoptedWithoutReapplyingIt() throws Exception {
    var fixture = fixture(false, true);
    Statement statement = mock(Statement.class);
    ResultSet versions = mock(ResultSet.class);
    when(fixture.connection.createStatement()).thenReturn(statement);
    when(statement.executeQuery("select version from ai_schema_migration order by version"))
        .thenReturn(versions);
    when(versions.next()).thenReturn(true, true, true, false);
    when(versions.getInt(1)).thenReturn(1, 2, 3);

    assertEquals(3, DatabaseMigrationConfig.detectLegacyBaseline(fixture.dataSource));
  }

  @Test
  void migrationHistoryGapsFailStartupInsteadOfSilentlySkippingSql() throws Exception {
    var fixture = fixture(false, true);
    Statement statement = mock(Statement.class);
    ResultSet versions = mock(ResultSet.class);
    when(fixture.connection.createStatement()).thenReturn(statement);
    when(statement.executeQuery("select version from ai_schema_migration order by version"))
        .thenReturn(versions);
    when(versions.next()).thenReturn(true, true, false);
    when(versions.getInt(1)).thenReturn(1, 3);

    IllegalStateException error =
        assertThrows(
            IllegalStateException.class,
            () -> DatabaseMigrationConfig.detectLegacyBaseline(fixture.dataSource));
    assertTrue(error.getMessage().contains("expected V2 but found V3"));
  }

  @Test
  void existingFlywayHistoryRemainsAuthoritative() throws Exception {
    var fixture = fixture(true, true);

    assertEquals(0, DatabaseMigrationConfig.detectLegacyBaseline(fixture.dataSource));
    verify(fixture.connection, never()).createStatement();
  }

  @Test
  void applicationArtifactContainsAiMigrationsButNotLegacyProductDataUpdate() {
    ClassLoader loader = getClass().getClassLoader();
    assertNotNull(loader.getResource("db/migration/V001__customer_risk.sql"));
    assertNotNull(
        loader.getResource("db/migration/V007__ai_audit_model_versions_and_activation_history.sql"));
    assertNotNull(loader.getResource("db/migration/V009__ai_management_observability.sql"));
    assertNotNull(loader.getResource("db/migration/V010__ai_model_registry_and_evaluation_manifest.sql"));
    assertNotNull(loader.getResource("db/migration/V011__ai_admin_lifecycle_commands.sql"));
    assertNotNull(loader.getResource("db/migration/V012__ai_dynamic_settings_and_rolling_window.sql"));
    assertNull(loader.getResource("db/migration/V008__replace_product_placeholder_with_jpg.sql"));
  }

  @Test
  void phaseTwoMigrationContainsDurableAuditIssuesAndReadinessDiagnostics() throws Exception {
    var resource = getClass().getClassLoader().getResourceAsStream("db/migration/V009__ai_management_observability.sql");
    assertNotNull(resource);
    String sql;
    try (resource) { sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8); }

    assertTrue(sql.contains("CREATE TABLE ai_audit_event"));
    assertTrue(sql.contains("CREATE TABLE ai_system_issue"));
    assertTrue(sql.contains("eligibility_training_class_distribution"));
    assertTrue(sql.contains("eligibility_evaluation_class_distribution"));
    assertTrue(sql.contains("left(issue.message,2000)"));
    assertTrue(sql.contains("p.name='ai.manage' AND upper(r.name)<>'CEO'"));
  }

  @Test
  void phaseThreeMigrationPreservesLegacyUnknownsAndAddsReproducibleManifests() throws Exception {
    var resource = getClass().getClassLoader().getResourceAsStream(
        "db/migration/V010__ai_model_registry_and_evaluation_manifest.sql");
    assertNotNull(resource);
    String sql;
    try (resource) { sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8); }

    assertTrue(sql.contains("CREATE TABLE ai_training_dataset_example"));
    assertTrue(sql.contains("evaluation_manifest_complete boolean NOT NULL DEFAULT false"));
    assertTrue(sql.contains("ADD COLUMN actor_id"));
    assertTrue(sql.contains("ADD COLUMN action_type"));
    assertFalse(sql.toLowerCase().contains("update ai_model_activation set actor_id"));
  }

  @Test
  void phaseFourMigrationAddsDurableCommandsProgressAndBoundedManualRetries() throws Exception {
    var resource = getClass().getClassLoader().getResourceAsStream(
        "db/migration/V011__ai_admin_lifecycle_commands.sql");
    assertNotNull(resource);
    String sql;
    try (resource) { sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8); }

    assertTrue(sql.contains("'QUEUED'"));
    assertTrue(sql.contains("idempotency_key"));
    assertTrue(sql.contains("progress_current"));
    assertTrue(sql.contains("heartbeat_at"));
    assertTrue(sql.contains("ai_job_manual_idempotency"));
    assertTrue(sql.contains("manual_retry_count BETWEEN 0 AND 3"));
  }

  @Test
  void phaseFiveMigrationAddsSettingsHistoryWindowMetadataAndIndexes() throws Exception {
    var resource = getClass().getClassLoader().getResourceAsStream(
        "db/migration/V012__ai_dynamic_settings_and_rolling_window.sql");
    assertNotNull(resource);
    String sql;
    try (resource) { sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8); }

    assertTrue(sql.contains("CREATE TABLE ai_setting"));
    assertTrue(sql.contains("CREATE TABLE ai_setting_history"));
    assertTrue(sql.contains("effective_configuration jsonb"));
    assertTrue(sql.contains("ai_risk_snapshot_window"));
    assertTrue(sql.contains("ai_order_observation_training_window"));
    assertFalse(sql.toLowerCase().contains("delete from ai_risk_snapshot"));
  }

  private static Fixture fixture(boolean flywayHistory, boolean aiHistory) throws Exception {
    DataSource dataSource = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    PreparedStatement relationQuery = mock(PreparedStatement.class);
    ResultSet flywayResult = result(flywayHistory);
    ResultSet aiResult = result(aiHistory);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.prepareStatement(anyString())).thenReturn(relationQuery);
    when(relationQuery.executeQuery()).thenReturn(flywayResult, aiResult);
    return new Fixture(dataSource, connection);
  }

  private static ResultSet result(boolean exists) throws Exception {
    ResultSet result = mock(ResultSet.class);
    when(result.next()).thenReturn(true);
    when(result.getBoolean(1)).thenReturn(exists);
    return result;
  }

  private record Fixture(DataSource dataSource, Connection connection) {}
}
