package com.ognjen.diplomski.ai.persistence;

import static com.ognjen.diplomski.ai.domain.RiskTypes.StaleReason.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class RiskAssessmentRowMapperTests {
  private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
  private static final UUID ASSESSED_MODEL =
      UUID.fromString("11111111-1111-1111-1111-111111111111");
  private static final UUID ACTIVE_MODEL =
      UUID.fromString("22222222-2222-2222-2222-222222222222");
  private final RiskAssessmentRowMapper mapper =
      new RiskAssessmentRowMapper(
          mock(ObjectMapper.class), Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void mapsMetadataFromTheModelThatGeneratedTheAssessment() throws Exception {
    ResultSet row = assessmentRow(NOW.minusSeconds(60), ASSESSED_MODEL, ASSESSED_MODEL, "ASSESSED");
    when(row.getString("model_version")).thenReturn("V014");
    when(row.getString("model_provenance")).thenReturn("SYNTHETIC_DEMO");

    var item = mapper.list(row);

    assertEquals(ASSESSED_MODEL, item.modelId());
    assertEquals("V014", item.modelVersion());
    assertEquals("SYNTHETIC_DEMO", item.modelProvenance());
    assertEquals(item.at(), item.assessedAt());
    assertFalse(item.stale());
    assertTrue(item.staleReasons().isEmpty());
  }

  @Test
  void exactTwoDayFreshnessBoundaryIsNotStale() throws Exception {
    ResultSet row = assessmentRow(NOW.minusSeconds(2 * 86_400), ASSESSED_MODEL, ASSESSED_MODEL, "ASSESSED");

    var item = mapper.list(row);

    assertFalse(item.stale());
    assertFalse(item.staleReasons().contains(OLDER_THAN_TWO_DAYS));
  }

  @Test
  void reportsAllApplicableStaleReasons() throws Exception {
    ResultSet row = assessmentRow(NOW.minusSeconds(2 * 86_400 + 1), ASSESSED_MODEL, ACTIVE_MODEL, "MODEL_UNAVAILABLE");

    var item = mapper.list(row);

    assertTrue(item.stale());
    assertEquals(
        List.of(OLDER_THAN_TWO_DAYS, PREVIOUS_MODEL, ASSESSMENT_UNAVAILABLE),
        item.staleReasons());
  }

  @Test
  void missingAssessmentAndUnavailableStateRemainDistinct() throws Exception {
    ResultSet row = assessmentRow(null, null, ACTIVE_MODEL, "MODEL_UNAVAILABLE");

    var item = mapper.batch(row);

    assertTrue(item.stale());
    assertEquals(List.of(MISSING_ASSESSMENT, ASSESSMENT_UNAVAILABLE), item.staleReasons());
    assertNull(item.modelId());
    assertNull(item.modelVersion());
    assertNull(item.modelProvenance());
  }

  @Test
  void mapsHistoricalMetadataAndModelTransitionWithoutUsingTheActiveModel() throws Exception {
    ResultSet row = mock(ResultSet.class);
    Instant assessedAt = NOW.minusSeconds(86_400);
    when(row.getTimestamp("at")).thenReturn(Timestamp.from(assessedAt));
    when(row.getString("level")).thenReturn("HIGH");
    when(row.getObject("model_id", UUID.class)).thenReturn(ASSESSED_MODEL);
    when(row.getString("model_version")).thenReturn("V003");
    when(row.getString("model_provenance")).thenReturn("UNVERIFIED");
    when(row.getBoolean("model_changed")).thenReturn(true);

    var item = mapper.history(row);

    assertEquals(assessedAt, item.assessedAt());
    assertEquals(ASSESSED_MODEL, item.modelId());
    assertEquals("V003", item.modelVersion());
    assertEquals("UNVERIFIED", item.modelProvenance());
    assertTrue(item.modelChanged());
  }

  private static ResultSet assessmentRow(
      Instant at, UUID modelId, UUID activeModelId, String status) throws Exception {
    ResultSet row = mock(ResultSet.class);
    when(row.getLong("id")).thenReturn(7L);
    when(row.getString("object_name")).thenReturn("Kupac");
    when(row.getString("level")).thenReturn("MEDIUM");
    when(row.getTimestamp("at")).thenReturn(at == null ? null : Timestamp.from(at));
    when(row.getString("status")).thenReturn(status);
    when(row.getObject("model_id", UUID.class)).thenReturn(modelId);
    when(row.getObject("active_version", UUID.class)).thenReturn(activeModelId);
    return row;
  }
}
