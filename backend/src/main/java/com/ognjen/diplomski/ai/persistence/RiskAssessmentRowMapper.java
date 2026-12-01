package com.ognjen.diplomski.ai.persistence;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.domain.CustomerFeatures;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;

/** Maps the joined analytics projection without mixing mapping into query construction. */
final class RiskAssessmentRowMapper {
  private final ObjectMapper mapper;
  private final Clock clock;

  RiskAssessmentRowMapper(ObjectMapper mapper) {
    this(mapper, Clock.systemUTC());
  }

  RiskAssessmentRowMapper(ObjectMapper mapper, Clock clock) {
    this.mapper = mapper;
    this.clock = clock;
  }

  Assessment detail(ResultSet result) throws SQLException {
    String level = result.getString("level"), data = result.getString("features");
    Instant at = at(result);
    Level risk = level == null ? Level.INSUFFICIENT_DATA : Level.valueOf(level);
    var staleReasons = staleReasons(result, at);
    return new Assessment(
        risk,
        at,
        result.getString("status"),
        data == null ? null : mapper.readValue(data, Features.class),
        result.getString("explanation") == null
            ? List.of()
            : List.of(mapper.readValue(result.getString("explanation"), String[].class)),
        CustomerFeatures.recommendation(risk),
        !staleReasons.isEmpty(),
        staleReasons,
        modelId(result),
        result.getString("model_version"),
        result.getString("model_provenance"),
        at);
  }

  RiskListItem list(ResultSet result) throws SQLException {
    String level = result.getString("level");
    Instant at = at(result);
    Level risk = level == null ? Level.INSUFFICIENT_DATA : Level.valueOf(level);
    var staleReasons = staleReasons(result, at);
    return new RiskListItem(
        result.getLong("id"),
        result.getString("object_name"),
        risk,
        result.getString("status"),
        at,
        CustomerFeatures.recommendation(risk),
        !staleReasons.isEmpty(),
        staleReasons,
        modelId(result),
        result.getString("model_version"),
        result.getString("model_provenance"),
        at);
  }

  RiskBatchItem batch(ResultSet result) throws SQLException {
    String level = result.getString("level");
    Instant at = at(result);
    var staleReasons = staleReasons(result, at);
    return new RiskBatchItem(
        result.getLong("id"),
        level == null ? Level.INSUFFICIENT_DATA : Level.valueOf(level),
        result.getString("status"),
        !staleReasons.isEmpty(),
        staleReasons,
        modelId(result),
        result.getString("model_version"),
        result.getString("model_provenance"),
        at);
  }

  RiskHistoryItem history(ResultSet result) throws SQLException {
    Instant at = at(result);
    return new RiskHistoryItem(
        at,
        at,
        Level.valueOf(result.getString("level")),
        modelId(result),
        result.getString("model_version"),
        result.getString("model_provenance"),
        result.getBoolean("model_changed"));
  }

  private static Instant at(ResultSet result) throws SQLException {
    Timestamp value = result.getTimestamp("at");
    return value == null ? null : value.toInstant();
  }

  private static UUID modelId(ResultSet result) throws SQLException {
    return result.getObject("model_id", UUID.class);
  }

  private List<StaleReason> staleReasons(ResultSet result, Instant at) throws SQLException {
    var reasons = new ArrayList<StaleReason>();
    if (at == null) reasons.add(StaleReason.MISSING_ASSESSMENT);
    if (at != null && at.isBefore(clock.instant().minus(Duration.ofDays(2))))
      reasons.add(StaleReason.OLDER_THAN_TWO_DAYS);
    UUID modelId = modelId(result);
    if (modelId != null && !Objects.equals(result.getObject("active_version", UUID.class), modelId))
      reasons.add(StaleReason.PREVIOUS_MODEL);
    if ("MODEL_UNAVAILABLE".equals(result.getString("status")))
      reasons.add(StaleReason.ASSESSMENT_UNAVAILABLE);
    return List.copyOf(reasons);
  }
}
