package com.ognjen.diplomski.config;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.api.MigrationVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Safely adopts the legacy AI migration ledger before Flyway owns future migrations. */
@Configuration(proxyBeanMethods = false)
public class DatabaseMigrationConfig {
  private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseMigrationConfig.class);
  private static final int LAST_LEGACY_AI_VERSION = 7;

  @Bean
  @ConditionalOnBean(DataSource.class)
  FlywayConfigurationCustomizer legacyAiMigrationBaseline(DataSource dataSource) {
    return configuration -> {
      int baselineVersion = detectLegacyBaseline(dataSource);
      configuration
          .baselineOnMigrate(true)
          .baselineVersion(MigrationVersion.fromVersion(Integer.toString(baselineVersion)))
          .baselineDescription("Legacy schema before automated migrations");
      if (baselineVersion > 0)
        LOGGER.info(
            "Adopting manually applied AI migrations through V{} before Flyway migration",
            baselineVersion);
    };
  }

  static int detectLegacyBaseline(DataSource dataSource) {
    try (var connection = dataSource.getConnection()) {
      if (relationExists(connection, "flyway_schema_history")) return 0;
      if (!relationExists(connection, "ai_schema_migration")) return 0;

      List<Integer> versions = new ArrayList<>();
      try (var statement = connection.createStatement();
          var rows = statement.executeQuery("select version from ai_schema_migration order by version")) {
        while (rows.next()) versions.add(rows.getInt(1));
      }
      if (versions.isEmpty()) return 0;
      for (int index = 0; index < versions.size(); index++) {
        int expected = index + 1;
        if (versions.get(index) != expected)
          throw new IllegalStateException(
              "Legacy AI migration history is not contiguous; expected V"
                  + expected
                  + " but found V"
                  + versions.get(index));
      }
      int latest = versions.getLast();
      if (latest > LAST_LEGACY_AI_VERSION)
        throw new IllegalStateException(
            "Legacy AI migration history contains unsupported V" + latest);
      return latest;
    } catch (SQLException error) {
      throw new IllegalStateException("Unable to inspect legacy database migration state", error);
    }
  }

  private static boolean relationExists(java.sql.Connection connection, String relation)
      throws SQLException {
    try (var statement = connection.prepareStatement("select to_regclass(?) is not null")) {
      statement.setString(1, "public." + relation);
      try (var row = statement.executeQuery()) {
        return row.next() && row.getBoolean(1);
      }
    }
  }
}
