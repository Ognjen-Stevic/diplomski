package com.ognjen.diplomski.ai.service;

import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.support.AiErrorMessages;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Best-effort durable issue tracking; it must never replace or recursively amplify a failure. */
@Service
public class AiIssueService {
  private static final Logger LOG = LoggerFactory.getLogger(AiIssueService.class);
  private final RiskStore store;

  public AiIssueService(RiskStore store) { this.store = store; }

  public void record(String area, String message) {
    try {
      String normalizedArea = normalizeArea(area);
      String safe = AiErrorMessages.safe(new IllegalStateException(message));
      int updated = store.db().update(
          "update ai_system_issue set last_seen_at=now(),occurrence_count=occurrence_count+1"
              + " where id=(select id from ai_system_issue where area=? and error_message=?"
              + " and resolved_at is null order by id desc limit 1)", normalizedArea, safe);
      if (updated == 0)
        store.db().update("insert into ai_system_issue(area,error_message) values (?,?)", normalizedArea, safe);
    } catch (RuntimeException trackingFailure) {
      LOG.warn("AI issue could not be persisted for area {}", area);
    }
  }

  public void resolve(String area) {
    try {
      store.db().update("update ai_system_issue set resolved_at=now() where area=? and resolved_at is null", normalizeArea(area));
    } catch (RuntimeException trackingFailure) {
      LOG.warn("AI issue recovery could not be persisted for area {}", area);
    }
  }

  private static String normalizeArea(String area) {
    if (area == null) return "OTHER";
    String value = area.toUpperCase(Locale.ROOT);
    return switch (value) {
      case "CAPTURE", "SNAPSHOT", "ASSESSMENT", "TRAINING", "SYSTEM" -> value;
      default -> "OTHER";
    };
  }
}
