package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiReportDtos.*;

import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Bounded, read-only operational reporting over persisted AI facts. */
@Service
public class AiOperationalReportService {
  public static final int MAX_TRAINING_DECISIONS = 1_000;
  public static final int MAX_HIGH_TRANSITIONS = 5_000;
  public static final Duration MAX_PERIOD = Duration.ofDays(366);

  private final RiskStore store;
  private final Clock clock;

  @Autowired
  public AiOperationalReportService(RiskStore store) {
    this(store, Clock.systemUTC());
  }

  AiOperationalReportService(RiskStore store, Clock clock) {
    this.store = store;
    this.clock = clock;
  }

  public OperationalReport report(Instant from, Instant to) {
    validatePeriod(from, to);
    Timestamp start = Timestamp.from(from);
    Timestamp end = Timestamp.from(to);
    List<String> limitations = new ArrayList<>();

    Map<String, Object> totals = store.db().queryForMap(
        "select"
            + " (select count(*) from ai_outbox_event where status='COMPLETED' and completed_at>=? and completed_at<?) processed,"
            + " (select count(*) from ai_risk_history where at>=? and at<?) assessments,"
            + " (select count(*) from ai_audit_event where severity='ERROR' and occurred_at>=? and occurred_at<?) errors,"
            + " (select count(*) from ai_job_execution where job_type='TRAINING' and started_at>=? and started_at<?) training_attempts,"
            + " (select count(*) from ai_model where promotion_decision='PROMOTED' and trained_at>=? and trained_at<?) promoted,"
            + " (select count(*) from ai_model where promotion_decision='REJECTED' and trained_at>=? and trained_at<?) rejected,"
            + " (select count(*) from ai_model where promotion_decision='KEPT_ACTIVE_MODEL' and trained_at>=? and trained_at<?) kept",
        start, end, start, end, start, end, start, end, start, end, start, end, start, end);

    Long retryAttempts = store.db().queryForObject(
        "select coalesce((select sum(greatest(attempts-1,0)+manual_retry_count)"
            + " from ai_outbox_event where completed_at>=? and completed_at<?),0)"
            + "+coalesce((select sum(greatest(attempts-1,0)+manual_retry_count)"
            + " from ai_assessment_work where completed_at>=? and completed_at<?),0)",
        Long.class, start, end, start, end);

    List<TrainingDecision> decisions = trainingDecisions(start, end);
    if (decisions.size() > MAX_TRAINING_DECISIONS) {
      decisions = new ArrayList<>(decisions.subList(0, MAX_TRAINING_DECISIONS));
      limitations.add("Prikaz odluka treninga je ograničen na " + MAX_TRAINING_DECISIONS + " najnovijih zapisa.");
    }

    List<RiskTrend> riskTrend = store.db().query(
        "select date(timezone('UTC',h.at)) risk_date,h.model_version model_id,m.model_version,m.provenance,"
            + "count(*) filter(where h.level='LOW') low_count,"
            + "count(*) filter(where h.level='MEDIUM') medium_count,"
            + "count(*) filter(where h.level='HIGH') high_count,"
            + "count(*) filter(where h.level not in ('LOW','MEDIUM','HIGH')) unavailable_count"
            + " from ai_risk_history h left join ai_model m on m.version=h.model_version"
            + " where h.at>=? and h.at<? group by risk_date,h.model_version,m.model_version,m.provenance"
            + " order by risk_date,h.model_version nulls first",
        (rs, row) -> new RiskTrend(rs.getObject("risk_date", LocalDate.class),
            rs.getObject("model_id", UUID.class),
            rs.getString(3) == null ? "BEZ_MODELA" : rs.getString(3), rs.getString("provenance"),
            rs.getLong("low_count"), rs.getLong("medium_count"), rs.getLong("high_count"),
            rs.getLong("unavailable_count")), start, end);

    List<HighRiskTransition> transitions = highRiskTransitions(start, end);
    if (transitions.size() > MAX_HIGH_TRANSITIONS) {
      transitions = new ArrayList<>(transitions.subList(0, MAX_HIGH_TRANSITIONS));
      limitations.add("Lista prelazaka u HIGH je ograničena na " + MAX_HIGH_TRANSITIONS + " najnovijih zapisa.");
    }
    limitations.add("Istorija rizika pre V001 ne postoji; statusi bez predikcije u istoriji nemaju sačuvan poseban razlog i prikazani su odvojeno od LOW/MEDIUM/HIGH.");
    limitations.add("Broj ponovnih pokušaja koristi trenutno sačuvane brojače završenih redova; prepisana istorija assessment reda ne može retroaktivno da se rekonstruiše.");

    Counts counts = new Counts(number(totals.get("processed")), number(totals.get("assessments")),
        number(totals.get("errors")), retryAttempts == null ? 0 : retryAttempts,
        number(totals.get("training_attempts")), number(totals.get("promoted")),
        number(totals.get("rejected")), number(totals.get("kept")));
    return new OperationalReport(from, to, clock.instant(),
        "Poluotvoreni UTC interval [from,to); trend je grupisan po UTC kalendarskom danu i modelu.",
        counts, List.copyOf(decisions), List.copyOf(riskTrend), List.copyOf(transitions),
        List.copyOf(limitations));
  }

  private List<TrainingDecision> trainingDecisions(Timestamp from, Timestamp to) {
    return store.db().query(
        "select j.id,j.started_at,j.completed_at,j.status,j.outcome,j.dataset_fingerprint,"
            + "m.version model_id,m.model_version,m.promotion_decision,m.promotion_reason"
            + " from ai_job_execution j left join ai_training_dataset d on d.fingerprint=j.dataset_fingerprint"
            + " left join ai_model m on m.version=d.model_version"
            + " where j.job_type='TRAINING' and j.started_at>=? and j.started_at<?"
            + " order by j.started_at desc,j.id desc limit ?",
        (rs, row) -> new TrainingDecision(rs.getObject("id", UUID.class),
            rs.getTimestamp("started_at").toInstant(), instant(rs.getTimestamp("completed_at")),
            rs.getString("status"), rs.getString("outcome"), rs.getString("dataset_fingerprint"),
            rs.getObject("model_id", UUID.class), rs.getString("model_version"),
            rs.getString("promotion_decision"), rs.getString("promotion_reason")),
        from, to, MAX_TRAINING_DECISIONS + 1);
  }

  private List<HighRiskTransition> highRiskTransitions(Timestamp from, Timestamp to) {
    return store.db().query(
        "select h.customer_id,concat_ws(' / ',nullif(c.object_name,''),nullif(c.company_name,'')) customer_name,"
            + "h.at,h.model_version model_id,m.model_version,m.provenance,previous.level previous_level,"
            + "exists(select 1 from ai_risk_activity contact where contact.customer_id=h.customer_id"
            + " and contact.assessment_at=h.at and contact.type='CONTACT') contact_recorded,"
            + "activity.type activity_type,activity.at activity_at"
            + " from ai_risk_history h join customer c on c.id=h.customer_id"
            + " left join ai_model m on m.version=h.model_version"
            + " left join lateral (select p.level from ai_risk_history p where p.customer_id=h.customer_id"
            + " and p.at<h.at order by p.at desc limit 1) previous on true"
            + " left join lateral (select a.type,a.at from ai_risk_activity a where a.customer_id=h.customer_id"
            + " and a.assessment_at=h.at order by a.at desc,a.id desc limit 1) activity on true"
            + " where h.level='HIGH' and h.at>=? and h.at<? and previous.level is distinct from 'HIGH'"
            + " order by h.at desc,h.customer_id limit ?",
        (rs, row) -> new HighRiskTransition(rs.getLong("customer_id"),
            Objects.toString(rs.getString("customer_name"), "Kupac " + rs.getLong("customer_id")),
            rs.getTimestamp("at").toInstant(), rs.getString("previous_level"),
            rs.getObject("model_id", UUID.class),
            rs.getString(5) == null ? "BEZ_MODELA" : rs.getString(5), rs.getString("provenance"),
            rs.getBoolean("contact_recorded"), rs.getString("activity_type"),
            instant(rs.getTimestamp("activity_at"))), from, to, MAX_HIGH_TRANSITIONS + 1);
  }

  public static void validatePeriod(Instant from, Instant to) {
    if (from == null || to == null)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from i to su obavezni.");
    if (!from.isBefore(to))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from mora biti pre to.");
    if (Duration.between(from, to).compareTo(MAX_PERIOD) > 0)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Period izveštaja ne može biti duži od 366 dana.");
  }

  private static long number(Object value) {
    return value == null ? 0 : ((Number) value).longValue();
  }

  private static Instant instant(Timestamp value) {
    return value == null ? null : value.toInstant();
  }
}
