package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiAdminDtos.*;

import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Read-oriented Phase 2 management facade. It never prepares datasets or starts AI work. */
@Service
public class AiAdminService {
  private static final long SNAPSHOT_LIMIT = 50_000;
  private static final long OBSERVATION_LIMIT = 500_000;
  private static final Set<String> JOB_TYPES = Set.of("CAPTURE", "SNAPSHOT", "ASSESSMENT", "ELIGIBILITY", "TRAINING", "MANUAL_TRAINING", "MODEL_ACTIVATION", "MODEL_ROLLBACK", "ASSESSMENT_REFRESH", "QUEUE_RETRY");
  private static final Set<String> JOB_STATUSES = Set.of("QUEUED", "RUNNING", "COMPLETED", "SKIPPED", "FAILED", "ABANDONED", "MISSED");
  private final RiskStore store;
  private final ObjectMapper json;
  private final Clock clock;
  private final boolean schedulingEnabled;
  private final Duration heartbeatTolerance;
  private final String snapshotCron;
  private final String trainingCron;
  private final ZoneId zone;
  private final AiSettingService settings;

  @Autowired
  public AiAdminService(
      RiskStore store,
      ObjectMapper json,
      AiSettingService settings,
      @Value("${ai.lifecycle.scheduling.enabled:true}") boolean schedulingEnabled,
      @Value("${ai.lifecycle.capture-delay-ms:60000}") long captureDelay,
      @Value("${app.ai.assessment.cron:0 15 2 * * *}") String snapshotCron,
      @Value("${app.ai.training.cron:0 0 3 * * SUN}") String trainingCron,
      @Value("${app.ai.time-zone:Europe/Belgrade}") String timeZone) {
    this(store, json, Clock.systemUTC(), schedulingEnabled, captureDelay, snapshotCron,
        trainingCron, ZoneId.of(timeZone), settings);
  }

  AiAdminService(RiskStore store, ObjectMapper json, Clock clock, boolean schedulingEnabled, long captureDelay, String snapshotCron, String trainingCron, ZoneId zone) {
    this(store, json, clock, schedulingEnabled, captureDelay, snapshotCron, trainingCron, zone, null);
  }

  AiAdminService(RiskStore store, ObjectMapper json, Clock clock, boolean schedulingEnabled,
      long captureDelay, String snapshotCron, String trainingCron, ZoneId zone,
      AiSettingService settings) {
    this.store = store;
    this.json = json;
    this.clock = clock;
    this.schedulingEnabled = schedulingEnabled;
    this.heartbeatTolerance = Duration.ofMillis(Math.max(180_000L, captureDelay * 3 + 30_000L));
    this.snapshotCron = snapshotCron;
    this.trainingCron = trainingCron;
    this.zone = zone;
    this.settings = settings;
  }

  public Status status() {
    try {
      return availableStatus();
    } catch (DataAccessException unavailable) {
      return unavailableStatus();
    }
  }

  private Status availableStatus() {
    AiEffectiveConfiguration configuration = settings == null ? null : settings.snapshot();
    Map<String, Object> state = store.db().queryForMap("select * from ai_system_state where singleton");
    Instant heartbeat = instant(state.get("scheduler_heartbeat_at"));
    Duration effectiveTolerance = configuration == null ? heartbeatTolerance
        : Duration.ofMillis(Math.max(180_000L,
            configuration.captureInterval().toMillis() * 3 + 30_000L));
    boolean stale = !schedulingEnabled || heartbeat == null
        || heartbeat.isBefore(clock.instant().minus(effectiveTolerance));
    ActiveModel model = activeModel();
    List<String> explanations = new ArrayList<>();
    if (!schedulingEnabled) explanations.add("Automatski AI raspored je isključen.");
    else if (stale) explanations.add("Heartbeat planera je zastareo; aplikacija ili AI planer možda ne radi.");
    if (model == null) explanations.add("Ne postoji aktivan upotrebljiv model. Kupci sa dovoljnim podacima čekaju model.");
    else explanations.add("AI podsistem ima aktivan model.");
    String explanation = String.join(" ", explanations);
    Readiness readiness = readiness(state);
    return new Status(
        Objects.toString(state.get("operational_status"), "STARTING"), heartbeat, stale, explanation, model,
        instant(state.get("last_capture_at")), instant(state.get("last_snapshot_at")),
        instant(state.get("last_assessment_refresh_at")), instant(state.get("last_eligibility_check_at")),
        instant(state.get("last_training_attempt_at")), string(state.get("last_training_outcome")),
        string(state.get("last_promotion_decision")), string(state.get("last_promotion_reason")),
        queue("ai_outbox_event"), queue("ai_assessment_work"), readiness, issues(false),
        next(configuration == null ? snapshotCron : configuration.snapshotCron(),
            configuration == null ? zone : configuration.timeZone()),
        next(configuration == null ? trainingCron : configuration.trainingCron(),
            configuration == null ? zone : configuration.timeZone()),
        capacity("ai_risk_snapshot", configuration == null ? SNAPSHOT_LIMIT : configuration.maximumSnapshots(), configuration),
        capacity("ai_order_observation", configuration == null ? OBSERVATION_LIMIT : configuration.maximumObservations(), configuration));
  }

  private Status unavailableStatus() {
    String explanation = "AI operativni podaci trenutno nisu dostupni jer veza sa bazom nije dostupna. "
        + "Status je DEGRADED; pokušajte ponovo nakon oporavka baze.";
    QueueStatus queue = new QueueStatus(0, 0, 0, null);
    Readiness readiness = new Readiness(0, 0, null, null, List.of(), null, null,
        List.of("Spremnost za trening nije moguće proveriti bez baze."),
        "Podaci o spremnosti trenutno nisu dostupni.");
    Capacity capacity = new Capacity(0, 0, 0, false);
    return new Status("DEGRADED", null, true, explanation, null, null, null, null, null,
        null, null, null, null, queue, queue, readiness, List.of(), null, null, capacity, capacity);
  }

  private ActiveModel activeModel() {
    var rows = store.db().queryForList(
        "select m.version,m.model_version,m.provenance,m.metrics,coalesce(a.activated_at,m.promoted_at) activated_at"
            + " from ai_model m left join lateral (select activated_at from ai_model_activation where model_id=m.version"
            + " order by activated_at desc,id desc limit 1) a on true where m.active=true and m.eligible=true and m.schema_version=1");
    if (rows.isEmpty()) return null;
    var row = rows.getFirst();
    Double macro = null;
    Map<String, Double> recall = new LinkedHashMap<>();
    try {
      @SuppressWarnings("unchecked") Map<String, Object> metrics = json.readValue((String) row.get("metrics"), Map.class);
      @SuppressWarnings("unchecked") Map<String, Object> tree = (Map<String, Object>) metrics.get("tree");
      if (tree != null) {
        macro = number(tree.get("macroF1"));
        Object values = tree.get("recall");
        if (values instanceof List<?> list && list.size() >= 3) {
          recall.put("LOW", number(list.get(0)));
          recall.put("MEDIUM", number(list.get(1)));
          recall.put("HIGH", number(list.get(2)));
        }
      }
    } catch (RuntimeException ignored) {
      // Legacy metrics remain explicitly unavailable instead of breaking operational monitoring.
    }
    return new ActiveModel((UUID) row.get("version"), string(row.get("model_version")), string(row.get("provenance")), instant(row.get("activated_at")), macro, recall);
  }

  private Readiness readiness(Map<String, Object> state) {
    AiEffectiveConfiguration configuration = settings == null ? null : settings.snapshot();
    int selectedMinimum = configuration == null ? 150 : configuration.minimumSelectedExamples();
    int trainingMinimum = configuration == null ? 90 : configuration.minimumTrainingExamples();
    int evaluationMinimum = configuration == null ? 30 : configuration.minimumEvaluationExamples();
    int perClassMinimum = configuration == null ? 10 : configuration.minimumExamplesPerClass();
    int mature = integer(state.get("eligible_sample_count"));
    int newMature = integer(state.get("new_mature_sample_count"));
    Integer training = nullableInteger(state.get("eligibility_training_count"));
    Integer evaluation = nullableInteger(state.get("eligibility_evaluation_count"));
    List<Integer> distribution = nullableIntegers(string(state.get("eligibility_class_distribution")));
    List<Integer> trainingDistribution = nullableIntegers(string(state.get("eligibility_training_class_distribution")));
    List<Integer> evaluationDistribution = nullableIntegers(string(state.get("eligibility_evaluation_class_distribution")));
    String reason = Objects.toString(state.get("eligibility_reason"), "Poslednja strukturirana provera još nije dostupna.");
    List<String> missing = new ArrayList<>();
    if (mature < selectedMinimum) missing.add("Nedostaje " + (selectedMinimum - mature) + " sazrelih, nepreklapajućih primera do minimuma " + selectedMinimum + ".");
    if (training != null && training < trainingMinimum) missing.add("Nedostaje " + (trainingMinimum - training) + " primera u trening delu.");
    if (evaluation != null && evaluation < evaluationMinimum) missing.add("Nedostaje " + (evaluationMinimum - evaluation) + " primera u evaluacionom delu.");
    addPartitionPrerequisites(missing, "trening", trainingDistribution, perClassMinimum);
    addPartitionPrerequisites(missing, "evaluacionom", evaluationDistribution, perClassMinimum);
    if (trainingDistribution == null || evaluationDistribution == null)
      missing.add("Raspodela klasa po trening i evaluacionom delu još nije izračunata.");
    return new Readiness(mature, newMature, training, evaluation, distribution == null ? List.of() : distribution,
        trainingDistribution, evaluationDistribution, List.copyOf(missing), reason);
  }

  private static void addPartitionPrerequisites(List<String> missing, String partition, List<Integer> distribution, int minimum) {
    if (distribution == null || distribution.size() < 3) return;
    String[] names = {"LOW", "MEDIUM", "HIGH"};
    for (int i = 0; i < 3; i++) if (distribution.get(i) < minimum)
      missing.add("Nedostaje " + (minimum - distribution.get(i)) + " " + names[i] + " primera u " + partition + " delu.");
  }

  private QueueStatus queue(String table) {
    if (!Set.of("ai_outbox_event", "ai_assessment_work").contains(table)) throw new IllegalArgumentException("Unsupported queue");
    Map<String, Object> row = store.db().queryForMap("select count(*) filter(where status='PENDING') pending,"
        + "count(*) filter(where status='PROCESSING') processing,count(*) filter(where status='FAILED') failed,"
        + "min(created_at) filter(where status='PENDING') oldest_pending from " + table);
    return new QueueStatus(longValue(row.get("pending")), longValue(row.get("processing")), longValue(row.get("failed")), instant(row.get("oldest_pending")));
  }

  private Capacity capacity(String table, long limit, AiEffectiveConfiguration configuration) {
    if (!Set.of("ai_risk_snapshot", "ai_order_observation").contains(table)) throw new IllegalArgumentException("Unsupported capacity");
    Long count;
    if (configuration == null) count = store.db().queryForObject("select count(*) from " + table, Long.class);
    else {
      Instant from = clock.instant().minus(configuration.trainingWindow());
      String column = "ai_risk_snapshot".equals(table) ? "at" : "created_at";
      count = store.db().queryForObject("select count(*) from " + table + " where " + column + ">=?",
          Long.class, Timestamp.from(from));
    }
    long current = count == null ? 0 : count;
    double percentage = limit == 0 ? 0 : 100.0 * current / limit;
    return new Capacity(current, limit, percentage, percentage >= 80);
  }

  public Page<Job> jobs(String type, String status, Instant from, Instant to, int page, int size, boolean groupCapture) {
    type = validate(type, JOB_TYPES, "type");
    status = validate(status, JOB_STATUSES, "status");
    validatePage(page, size);
    SqlFilter filter = jobFilter(type, status, from, to, groupCapture);
    String cte = "with entries as (" + filter.sql + ") ";
    Long total = store.db().queryForObject(cte + "select count(*) from entries", Long.class, filter.args.toArray());
    List<Object> args = new ArrayList<>(filter.args); args.add(size); args.add((long) page * size);
    var content = store.db().query(cte + "select * from entries order by started_at desc,id desc nulls last limit ? offset ?", (rs, n) -> new Job(
        rs.getObject("id", UUID.class), rs.getString("job_type"), rs.getString("status"), rs.getTimestamp("started_at").toInstant(),
        rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(),
        rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"), rs.getString("outcome"), rs.getString("error_message"),
        readObject(rs.getString("details")), rs.getString("schedule_key"), rs.getBoolean("grouped"), rs.getLong("execution_count"),
        rs.getLong("successful_count"), rs.getLong("unsuccessful_count"), rs.getString("trigger_type"),
        nullableLong(rs, "actor_id"), rs.getObject("parent_job_id", UUID.class), rs.getLong("progress_current"),
        nullableLong(rs, "progress_total"), instant(rs.getTimestamp("heartbeat_at"))), args.toArray());
    return page(content, total == null ? 0 : total, page, size);
  }

  private SqlFilter jobFilter(String type, String status, Instant from, Instant to, boolean groupCapture) {
    StringBuilder base = new StringBuilder(" where 1=1"); List<Object> args = new ArrayList<>();
    if (status != null) { base.append(" and status=?"); args.add(status); }
    if (from != null) { base.append(" and started_at>=?"); args.add(Timestamp.from(from)); }
    if (to != null) { base.append(" and started_at<?"); args.add(Timestamp.from(to)); }
    if (!groupCapture || (type != null && !"CAPTURE".equals(type))) {
      if (type != null) { base.append(" and job_type=?"); args.add(type); }
      return new SqlFilter(individualSql(base.toString()), args);
    }
    String capture = "select null::uuid id,'CAPTURE'::text job_type,case"
        + " when count(*) filter(where status='MISSED')>0 then 'MISSED'"
        + " when count(*) filter(where status='FAILED')>0 then 'FAILED'"
        + " when count(*) filter(where status='ABANDONED')>0 then 'ABANDONED'"
        + " when count(*) filter(where status='RUNNING')>0 then 'RUNNING'"
        + " when count(*) filter(where status='COMPLETED')>0 then 'COMPLETED' else 'SKIPPED' end status,"
        + "date_trunc('hour',started_at) started_at,max(completed_at) completed_at,(extract(epoch from (max(completed_at)-date_trunc('hour',started_at)))*1000)::bigint duration_ms,"
        + "'Grupisana obrada trebovanja'::text outcome,null::text error_message,null::text details,null::text schedule_key,true grouped,count(*) execution_count,"
        + "count(*) filter(where status in ('COMPLETED','SKIPPED')) successful_count,count(*) filter(where status not in ('COMPLETED','SKIPPED')) unsuccessful_count,"
        + "null::text trigger_type,null::bigint actor_id,null::uuid parent_job_id,0::bigint progress_current,"
        + "null::bigint progress_total,null::timestamptz heartbeat_at"
        + " from ai_job_execution" + base + " and job_type='CAPTURE' group by date_trunc('hour',started_at)";
    if ("CAPTURE".equals(type)) return new SqlFilter(capture, args);
    String nonCaptureBase = base + " and job_type<>'CAPTURE'";
    List<Object> doubled = new ArrayList<>(args); doubled.addAll(args);
    return new SqlFilter(capture + " union all " + individualSql(nonCaptureBase), doubled);
  }

  private static String individualSql(String where) {
    return "select id,job_type,status,started_at,completed_at,case when completed_at is null then null else (extract(epoch from (completed_at-started_at))*1000)::bigint end duration_ms,"
        + "outcome,error_message,details,schedule_key,false grouped,1::bigint execution_count,case when status in ('COMPLETED','SKIPPED') then 1 else 0 end::bigint successful_count,"
        + "case when status not in ('COMPLETED','SKIPPED') then 1 else 0 end::bigint unsuccessful_count,"
        + "trigger_type,actor_id,parent_job_id,progress_current,progress_total,heartbeat_at"
        + " from ai_job_execution" + where;
  }

  public Job job(UUID id) {
    var rows = store.db().query("select id,job_type,status,started_at,completed_at,case when completed_at is null then null else (extract(epoch from (completed_at-started_at))*1000)::bigint end duration_ms,outcome,error_message,details,schedule_key,trigger_type,actor_id,parent_job_id,progress_current,progress_total,heartbeat_at from ai_job_execution where id=?", (rs, n) -> new Job(
        rs.getObject("id", UUID.class), rs.getString("job_type"), rs.getString("status"), rs.getTimestamp("started_at").toInstant(),
        rs.getTimestamp("completed_at") == null ? null : rs.getTimestamp("completed_at").toInstant(), rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"),
        rs.getString("outcome"), rs.getString("error_message"), readObject(rs.getString("details")), rs.getString("schedule_key"), false, 1, Set.of("COMPLETED","SKIPPED").contains(rs.getString("status")) ? 1 : 0, Set.of("COMPLETED","SKIPPED").contains(rs.getString("status")) ? 0 : 1,
        rs.getString("trigger_type"), nullableLong(rs,"actor_id"), rs.getObject("parent_job_id",UUID.class),
        rs.getLong("progress_current"), nullableLong(rs,"progress_total"), instant(rs.getTimestamp("heartbeat_at"))), id);
    return rows.stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "AI job not found"));
  }

  public AuditPage audit(String event, Instant from, Instant to, int page, int size) {
    validatePage(page, size);
    StringBuilder where = new StringBuilder(" where 1=1"); List<Object> args = new ArrayList<>();
    if (event != null && !event.isBlank()) { where.append(" and event_type=?"); args.add(event.trim()); }
    if (from != null) { where.append(" and occurred_at>=?"); args.add(Timestamp.from(from)); }
    if (to != null) { where.append(" and occurred_at<?"); args.add(Timestamp.from(to)); }
    Long total = store.db().queryForObject("select count(*) from ai_audit_event" + where, Long.class, args.toArray());
    args.add(size); args.add((long) page * size);
    var content = store.db().query("select * from ai_audit_event" + where + " order by occurred_at desc,id desc limit ? offset ?", (rs, n) -> new AuditEvent(
        rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(), rs.getString("event_type"), rs.getString("severity"),
        rs.getObject("actor_id") == null ? null : rs.getLong("actor_id"), rs.getString("correlation_id"), rs.getObject("job_id", UUID.class),
        rs.getObject("model_id", UUID.class), rs.getString("model_version"), rs.getObject("customer_id") == null ? null : rs.getLong("customer_id"),
        rs.getString("status"), rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"), readObject(rs.getString("details"))), args.toArray());
    return new AuditPage(content, total == null ? 0 : total, pages(total == null ? 0 : total, size), page, size,
        "Trajna PostgreSQL istorija počinje migracijom V009; stariji rotirajući JSONL zapisi ostaju samo na serveru.");
  }

  public Issue acknowledge(long id, AppUserPrincipal actor) {
    int updated = store.db().update("update ai_system_issue set acknowledged_at=coalesce(acknowledged_at,now()),acknowledged_by=coalesce(acknowledged_by,?) where id=?", actor.id(), id);
    if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "AI issue not found");
    store.db().update("insert into ai_audit_event(event_type,severity,actor_id,status,details) values ('AI_ISSUE_ACKNOWLEDGED','INFO',?,'ACKNOWLEDGED',jsonb_build_object('issueId',?))", actor.id(), id);
    return issue(id);
  }

  private List<Issue> issues(boolean includeResolved) {
    return store.db().query("select * from ai_system_issue" + (includeResolved ? "" : " where resolved_at is null") + " order by occurred_at desc,id desc limit 100", (rs,n) -> issue(rs));
  }

  private Issue issue(long id) {
    return store.db().query("select * from ai_system_issue where id=?", (rs,n) -> issue(rs), id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "AI issue not found"));
  }

  private static Issue issue(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new Issue(rs.getLong("id"),rs.getString("area"),rs.getString("error_message"),rs.getTimestamp("occurred_at").toInstant(),rs.getTimestamp("last_seen_at").toInstant(),rs.getInt("occurrence_count"),
        rs.getTimestamp("acknowledged_at") == null ? null : rs.getTimestamp("acknowledged_at").toInstant(),rs.getObject("acknowledged_by") == null ? null : rs.getLong("acknowledged_by"),
        rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant());
  }

  private Instant next(String cron, ZoneId effectiveZone) {
    if (!schedulingEnabled) return null;
    ZonedDateTime value = CronExpression.parse(cron).next(ZonedDateTime.ofInstant(clock.instant(), effectiveZone));
    return value == null ? null : value.toInstant();
  }

  private Object readObject(String value) {
    if (value == null || value.isBlank()) return null;
    try { return json.readValue(value, Object.class); } catch (RuntimeException ignored) { return value; }
  }

  private List<Integer> integers(String value) {
    if (value == null) return List.of();
    try { return Arrays.stream(json.readValue(value, int[].class)).boxed().toList(); }
    catch (RuntimeException ignored) { return List.of(); }
  }
  private List<Integer> nullableIntegers(String value) { return value == null ? null : integers(value); }

  private static void validatePage(int page, int size) {
    if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page must be >= 0 and size between 1 and 100");
  }
  private static String validate(String value, Set<String> allowed, String name) {
    if (value == null || value.isBlank()) return null;
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    if (!allowed.contains(normalized)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported " + name);
    return normalized;
  }
  private static <T> Page<T> page(List<T> content,long total,int page,int size) { return new Page<>(content,total,pages(total,size),page,size); }
  private static int pages(long total,int size) { return total == 0 ? 0 : (int)((total+size-1)/size); }
  private static String string(Object value) { return value == null ? null : value.toString(); }
  private static Instant instant(Object value) { return value instanceof Timestamp t ? t.toInstant() : value instanceof OffsetDateTime o ? o.toInstant() : value instanceof Instant i ? i : null; }
  private static long longValue(Object value) { return value == null ? 0 : ((Number)value).longValue(); }
  private static int integer(Object value) { return value == null ? 0 : ((Number)value).intValue(); }
  private static Integer nullableInteger(Object value) { return value == null ? null : ((Number)value).intValue(); }
  private static Double number(Object value) { return value instanceof Number n ? n.doubleValue() : null; }
  private static Long nullableLong(java.sql.ResultSet rows, String column) throws java.sql.SQLException {
    return rows.getObject(column) == null ? null : rows.getLong(column);
  }
  private record SqlFilter(String sql,List<Object> args) {}
}
