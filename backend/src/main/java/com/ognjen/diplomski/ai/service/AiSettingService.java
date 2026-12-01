package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiSettingDtos.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import com.ognjen.diplomski.security.AppUserPrincipal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Typed runtime AI settings. Every consumer receives an immutable operation snapshot. */
@Service
public class AiSettingService {
  public static final String PAUSE_TRAINING = "runtime.pause.training";
  public static final String PAUSE_SNAPSHOTS = "runtime.pause.snapshots";
  public static final String PAUSE_ALL = "runtime.pause.all";

  private record Definition(
      String key, String group, String defaultValue, String type, String minimum,
      String maximum, List<String> allowed, String description, String impact) {}

  private final RiskStore store;
  private final ObjectProvider<PlatformTransactionManager> transactionManagers;
  private final LinkedHashMap<String, Definition> definitions;
  private volatile boolean initialized;

  public AiSettingService(
      RiskStore store,
      ObjectProvider<PlatformTransactionManager> transactionManagers,
      Environment environment) {
    this.store = store;
    this.transactionManagers = transactionManagers;
    this.definitions = definitions(environment);
  }

  public List<Setting> settings() {
    ensureRows();
    return store.db().query(
        "select s.*,coalesce(nullif(trim(concat_ws(' ',u.first_name,u.last_name)),''),u.email) actor_name"
            + " from ai_setting s left join app_user u on u.id=s.updated_by"
            + " order by s.setting_group,s.setting_key",
        (rs, n) -> map(rs));
  }

  public Setting update(
      String key, UpdateRequest request, AppUserPrincipal actor) {
    return change(key, request.value(), "UPDATED", request.reason(), request.expectedVersion(), actor);
  }

  public Setting reset(String key, String reason, AppUserPrincipal actor) {
    Definition definition = definition(key);
    return change(key, definition.defaultValue(), "RESET", reason, null, actor);
  }

  public Setting pause(String scope, boolean paused, String reason, AppUserPrincipal actor) {
    String key = switch (scope.trim().toUpperCase(Locale.ROOT)) {
      case "TRAINING" -> PAUSE_TRAINING;
      case "SNAPSHOTS" -> PAUSE_SNAPSHOTS;
      case "ALL" -> PAUSE_ALL;
      default -> throw bad("Nepoznata oblast pauze.");
    };
    return change(key, Boolean.toString(paused), paused ? "PAUSED" : "RESUMED", reason, null, actor);
  }

  private Setting change(
      String key,
      String value,
      String action,
      String reason,
      Long expectedVersion,
      AppUserPrincipal actor) {
    Definition definition = definition(key);
    if (reason == null || reason.isBlank() || reason.trim().length() > 500)
      throw bad("Razlog je obavezan i može imati najviše 500 znakova.");
    String normalized = normalize(definition, value);
    ensureRows();
    return Objects.requireNonNull(new TransactionTemplate(transactionManagers.getObject()).execute(tx -> {
      Map<String, Object> current = store.db().queryForMap(
          "select setting_value,version from ai_setting where setting_key=? for update", key);
      long version = ((Number) current.get("version")).longValue();
      if (expectedVersion != null && expectedVersion != version)
        throw new ResponseStatusException(HttpStatus.CONFLICT,
            "Podešavanje je u međuvremenu izmenjeno. Osvežite stranicu.");
      String old = Objects.toString(current.get("setting_value"));
      Map<String, String> proposed = values();
      proposed.put(key, normalized);
      validateAll(proposed);
      if (!Objects.equals(old, normalized)) {
        store.db().update(
            "update ai_setting set setting_value=?,updated_at=now(),updated_by=?,version=version+1"
                + " where setting_key=? and version=?",
            normalized, actor.id(), key, version);
        store.db().update(
            "insert into ai_setting_history(setting_key,old_value,new_value,action,reason,actor_id)"
                + " values (?,?,?,?,?,?)",
            key, old, normalized, action, reason.trim(), actor.id());
        store.db().update(
            "insert into ai_audit_event(event_type,severity,actor_id,status,details)"
                + " values ('AI_SETTING_CHANGED','INFO',?,'COMPLETED',?::jsonb)",
            actor.id(), store.json(Map.of("key", key, "oldValue", old, "newValue", normalized,
                "action", action, "reason", reason.trim())));
      }
      return setting(key);
    }));
  }

  public List<History> history(String key, int page, int size) {
    ensureRows();
    if (page < 0 || size < 1 || size > 100) throw bad("Neispravna paginacija.");
    List<Object> args = new ArrayList<>();
    String where = "";
    if (key != null && !key.isBlank()) {
      definition(key);
      where = " where h.setting_key=?";
      args.add(key);
    }
    args.add(size);
    args.add((long) page * size);
    return store.db().query(
        "select h.*,coalesce(nullif(trim(concat_ws(' ',u.first_name,u.last_name)),''),u.email) actor_name"
            + " from ai_setting_history h left join app_user u on u.id=h.actor_id" + where
            + " order by h.changed_at desc,h.id desc limit ? offset ?",
        (rs, n) -> new History(rs.getLong("id"), rs.getString("setting_key"),
            rs.getString("old_value"), rs.getString("new_value"), rs.getString("action"),
            rs.getString("reason"), rs.getTimestamp("changed_at").toInstant(),
            rs.getObject("actor_id") == null ? null : rs.getLong("actor_id"),
            rs.getString("actor_name")), args.toArray());
  }

  public SchedulePreview schedulePreview(Instant now) {
    AiEffectiveConfiguration configuration = snapshot();
    return new SchedulePreview(configuration.timeZone().getId(),
        next(configuration.snapshotCron(), configuration.timeZone(), now),
        next(configuration.trainingCron(), configuration.timeZone(), now),
        configuration.automaticProcessingPaused(), configuration.snapshotsPaused(),
        configuration.automaticTrainingPaused());
  }

  public AiEffectiveConfiguration snapshot() {
    Map<String, String> value = values();
    validateAll(value);
    return new AiEffectiveConfiguration(
        Instant.now(), integer(value, "training.maximum-snapshots"),
        integer(value, "training.maximum-observations"),
        Duration.parse(value.get("training.rolling-window")),
        integer(value, "training.minimum-selected-examples"),
        integer(value, "training.minimum-training-examples"),
        integer(value, "training.minimum-evaluation-examples"),
        integer(value, "training.minimum-examples-per-class"),
        decimal(value, "training.chronological-split-ratio"),
        integer(value, "training.outcome-maturity-days"),
        decimal(value, "gates.baseline.macro-f1-improvement"),
        decimal(value, "gates.baseline.minimum-recall"),
        decimal(value, "gates.active.macro-f1-improvement"),
        decimal(value, "gates.active.maximum-recall-decrease"),
        value.get("tree.split-rule"), integer(value, "tree.maximum-depth"),
        integer(value, "tree.maximum-nodes"), integer(value, "tree.node-size"),
        integer(value, "assessment.minimum-relationship-days"),
        integer(value, "assessment.minimum-orders-90-days"),
        Duration.parse(value.get("capture.maximum-continuity-gap")),
        integer(value, "performance.queue-batch-size"),
        integer(value, "performance.assessment-refresh-batch-size"),
        integer(value, "performance.maximum-attempts"),
        Duration.parse(value.get("performance.training-lease")),
        value.get("schedule.snapshot-cron"), value.get("schedule.training-cron"),
        ZoneId.of(value.get("schedule.time-zone")),
        Duration.parse(value.get("schedule.capture-interval")),
        bool(value, PAUSE_TRAINING), bool(value, PAUSE_SNAPSHOTS), bool(value, PAUSE_ALL), value);
  }

  private Setting setting(String key) {
    return store.db().query(
        "select s.*,coalesce(nullif(trim(concat_ws(' ',u.first_name,u.last_name)),''),u.email) actor_name"
            + " from ai_setting s left join app_user u on u.id=s.updated_by where s.setting_key=?",
        (rs, n) -> map(rs), key).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Podešavanje ne postoji."));
  }

  private Setting map(java.sql.ResultSet rs) throws java.sql.SQLException {
    String current = rs.getString("setting_value");
    String defaultValue = rs.getString("default_value");
    String[] allowed = store.read(rs.getString("allowed_values"), String[].class);
    return new Setting(rs.getString("setting_key"), rs.getString("setting_group"), current,
        defaultValue, rs.getString("data_type"), rs.getString("minimum_value"),
        rs.getString("maximum_value"), allowed == null ? List.of() : List.of(allowed),
        rs.getString("description"), rs.getString("impact"),
        rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toInstant(),
        rs.getObject("updated_by") == null ? null : rs.getLong("updated_by"),
        rs.getString("actor_name"), rs.getLong("version"), !Objects.equals(current, defaultValue));
  }

  private Map<String, String> values() {
    ensureRows();
    Map<String, String> result = new LinkedHashMap<>();
    store.db().queryForList("select setting_key,setting_value from ai_setting")
        .forEach(row -> result.put(Objects.toString(row.get("setting_key")),
            Objects.toString(row.get("setting_value"))));
    definitions.forEach((key, definition) -> result.putIfAbsent(key, definition.defaultValue()));
    return result;
  }

  private synchronized void ensureRows() {
    if (initialized) return;
    for (Definition definition : definitions.values())
      store.db().update(
          "insert into ai_setting(setting_key,setting_value,default_value,data_type,minimum_value,"
              + "maximum_value,allowed_values,setting_group,description,impact)"
              + " values (?,?,?,?,?,?,?::jsonb,?,?,?) on conflict(setting_key) do nothing",
          definition.key(), definition.defaultValue(), definition.defaultValue(), definition.type(),
          definition.minimum(), definition.maximum(), store.json(definition.allowed()),
          definition.group(), definition.description(), definition.impact());
    initialized = true;
  }

  private Definition definition(String key) {
    Definition definition = definitions.get(key);
    if (definition == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Podešavanje ne postoji.");
    return definition;
  }

  private String normalize(Definition definition, String raw) {
    if (raw == null || raw.isBlank()) throw bad("Vrednost je obavezna.");
    String value = raw.trim();
    try {
      switch (definition.type()) {
        case "INTEGER" -> value = Integer.toString(Integer.parseInt(value));
        case "DECIMAL" -> value = Double.toString(Double.parseDouble(value));
        case "BOOLEAN" -> {
          if (!Set.of("true", "false").contains(value.toLowerCase(Locale.ROOT)))
            throw new IllegalArgumentException();
          value = value.toLowerCase(Locale.ROOT);
        }
        case "DURATION" -> value = Duration.parse(value.toUpperCase(Locale.ROOT)).toString();
        case "CRON" -> { CronExpression.parse(value); }
        case "TIME_ZONE" -> value = ZoneId.of(value).getId();
        case "ENUM" -> {
          value = value.toUpperCase(Locale.ROOT);
          if (!definition.allowed().contains(value)) throw new IllegalArgumentException();
        }
        default -> throw new IllegalStateException("Unknown setting data type");
      }
    } catch (RuntimeException error) {
      throw bad("Vrednost nije ispravna za tip " + definition.type() + ".");
    }
    validateRange(definition, value);
    return value;
  }

  private void validateAll(Map<String, String> values) {
    for (Definition definition : definitions.values())
      normalize(definition, values.get(definition.key()));
    int selected = integer(values, "training.minimum-selected-examples");
    int training = integer(values, "training.minimum-training-examples");
    int evaluation = integer(values, "training.minimum-evaluation-examples");
    int perClass = integer(values, "training.minimum-examples-per-class");
    if (selected < training + evaluation)
      throw bad("Minimum izabranih primera mora pokriti trening i evaluacioni deo.");
    if (training < perClass * 3 || evaluation < perClass * 3)
      throw bad("Minimum po klasi nije moguć u trening ili evaluacionom delu.");
    if (integer(values, "training.maximum-snapshots") < selected)
      throw bad("Limit snapshot-a mora biti veći od minimuma izabranih primera.");
    Duration window = Duration.parse(values.get("training.rolling-window"));
    int horizon = integer(values, "training.outcome-maturity-days");
    if (window.compareTo(Duration.ofDays(horizon * 2L)) < 0)
      throw bad("Klizni prozor mora biti najmanje dvostruko duži od horizonta ishoda.");
    if (integer(values, "tree.maximum-nodes") < 3)
      throw bad("Stablo mora dozvoliti najmanje tri čvora.");
    if (Duration.parse(values.get("capture.maximum-continuity-gap"))
        .compareTo(Duration.parse(values.get("schedule.capture-interval"))) < 0)
      throw bad("Dozvoljeni prekid kontinuiteta ne može biti kraći od capture intervala.");
  }

  private static void validateRange(Definition definition, String value) {
    if (definition.minimum() == null && definition.maximum() == null) return;
    if ("INTEGER".equals(definition.type())) {
      int number = Integer.parseInt(value);
      if ((definition.minimum() != null && number < Integer.parseInt(definition.minimum()))
          || (definition.maximum() != null && number > Integer.parseInt(definition.maximum())))
        throw bad("Vrednost je van dozvoljenog opsega.");
    } else if ("DECIMAL".equals(definition.type())) {
      double number = Double.parseDouble(value);
      if (!Double.isFinite(number)
          || (definition.minimum() != null && number < Double.parseDouble(definition.minimum()))
          || (definition.maximum() != null && number > Double.parseDouble(definition.maximum())))
        throw bad("Vrednost je van dozvoljenog opsega.");
    } else if ("DURATION".equals(definition.type())) {
      Duration duration = Duration.parse(value);
      if ((definition.minimum() != null && duration.compareTo(Duration.parse(definition.minimum())) < 0)
          || (definition.maximum() != null && duration.compareTo(Duration.parse(definition.maximum())) > 0))
        throw bad("Trajanje je van dozvoljenog opsega.");
    }
  }

  private static Instant next(String cron, ZoneId zone, Instant now) {
    ZonedDateTime next = CronExpression.parse(cron).next(now.atZone(zone));
    return next == null ? null : next.toInstant();
  }

  private static int integer(Map<String, String> values, String key) {
    return Integer.parseInt(values.get(key));
  }

  private static double decimal(Map<String, String> values, String key) {
    return Double.parseDouble(values.get(key));
  }

  private static boolean bool(Map<String, String> values, String key) {
    return Boolean.parseBoolean(values.get(key));
  }

  private static ResponseStatusException bad(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private static LinkedHashMap<String, Definition> definitions(Environment environment) {
    LinkedHashMap<String, Definition> values = new LinkedHashMap<>();
    add(values, "training.maximum-snapshots", "Trening", env(environment, "ai.training.maximum-snapshots", "50000"), "INTEGER", "1000", "200000", List.of(), "Maksimalan broj snapshot-a u jednom kliznom prozoru.", "Memorijska zaštita; ne broji istorijske redove van prozora.");
    add(values, "training.maximum-observations", "Trening", env(environment, "ai.training.maximum-observations", "500000"), "INTEGER", "10000", "2000000", List.of(), "Maksimalan broj opservacija u radnom prozoru.", "Veća vrednost povećava potrošnju memorije tokom pripreme.");
    add(values, "training.rolling-window", "Trening", env(environment, "ai.training.rolling-window", "P365D"), "DURATION", "P120D", "P1825D", List.of(), "Klizni period iz kog se biraju snapshot-i.", "Istorija se ne briše; samo se ograničava radni skup.");
    add(values, "training.minimum-selected-examples", "Trening", "150", "INTEGER", "90", "10000", List.of(), "Minimum sazrelih nepreklapajućih primera.", "Viši minimum smanjuje verovatnoću treninga na slabom uzorku.");
    add(values, "training.minimum-training-examples", "Trening", "90", "INTEGER", "60", "8000", List.of(), "Minimum primera u trening delu.", "Mora biti usklađen sa minimumom po klasi.");
    add(values, "training.minimum-evaluation-examples", "Trening", "30", "INTEGER", "30", "4000", List.of(), "Minimum primera u evaluacionom delu.", "Premali skup daje nepouzdane metrike.");
    add(values, "training.minimum-examples-per-class", "Trening", "10", "INTEGER", "10", "1000", List.of(), "Minimum LOW, MEDIUM i HIGH primera po particiji.", "Sprečava evaluaciju bez zastupljene klase.");
    add(values, "training.chronological-split-ratio", "Trening", "0.7", "DECIMAL", "0.6", "0.85", List.of(), "Udeo hronološkog preseka.", "Menja odnos starijih trening i novijih evaluacionih primera.");
    add(values, "training.outcome-maturity-days", "Trening", "60", "INTEGER", "30", "180", List.of(), "Broj dana potreban da ishod sazri.", "Promena menja značenje oznake i kompatibilnost modela.");
    add(values, "gates.baseline.macro-f1-improvement", "Uslovi za aktivaciju", "0.02", "DECIMAL", "0.001", "0.2", List.of(), "Potrebno poboljšanje macro-F1 u odnosu na osnovni model.", "Niža vrednost olakšava prolaz kandidata.");
    add(values, "gates.baseline.minimum-recall", "Uslovi za aktivaciju", "0.4", "DECIMAL", "0.1", "1.0", List.of(), "Minimalni odziv svake klase.", "Nulta vrednost nije dozvoljena.");
    add(values, "gates.active.macro-f1-improvement", "Uslovi za aktivaciju", "0.02", "DECIMAL", "0.001", "0.2", List.of(), "Potrebno poboljšanje u odnosu na aktivni model.", "Štiti od zamene bez dokazane koristi.");
    add(values, "gates.active.maximum-recall-decrease", "Uslovi za aktivaciju", "0.05", "DECIMAL", "0.0", "0.2", List.of(), "Najveći dozvoljeni pad odziva jedne klase.", "Manja vrednost pooštrava zaštitu klasa.");
    add(values, "tree.split-rule", "Trening", "GINI", "ENUM", null, null, List.of("GINI"), "Pravilo podele Decision Tree modela.", "Trenutna implementacija bezbedno podržava GINI.");
    add(values, "tree.maximum-depth", "Trening", "5", "INTEGER", "2", "20", List.of(), "Maksimalna dubina stabla.", "Veće stablo je složenije i sklonije prenaučenosti.");
    add(values, "tree.maximum-nodes", "Trening", "16", "INTEGER", "4", "512", List.of(), "Maksimalan broj čvorova.", "Ograničava složenost i veličinu artefakta.");
    add(values, "tree.node-size", "Trening", "10", "INTEGER", "2", "1000", List.of(), "Minimalna veličina čvora.", "Veća vrednost proizvodi jednostavnije stablo.");
    add(values, "assessment.minimum-relationship-days", "Procena", "90", "INTEGER", "30", "3650", List.of(), "Minimalno trajanje odnosa sa kupcem.", "Kupci ispod minimuma ostaju bez procene.");
    add(values, "assessment.minimum-orders-90-days", "Procena", "3", "INTEGER", "2", "100", List.of(), "Minimalni broj porudžbina u 90 dana.", "Pozitivan volumen ostaje obavezan.");
    add(values, "capture.maximum-continuity-gap", "Performanse", "PT36H", "DURATION", "PT24H", "P7D", List.of(), "Najveći dozvoljeni prekid capture kontinuiteta.", "Veća vrednost prihvata manje potpunu istoriju.");
    add(values, "performance.queue-batch-size", "Performanse", "100", "INTEGER", "10", "1000", List.of(), "Broj stavki reda po capture ciklusu.", "Veća vrednost povećava opterećenje jednog ciklusa.");
    add(values, "performance.assessment-refresh-batch-size", "Performanse", "500", "INTEGER", "50", "2000", List.of(), "Broj kupaca po refresh strani.", "Kontroliše memoriju i trajanje transakcija.");
    add(values, "performance.maximum-attempts", "Performanse", env(environment, "ai.lifecycle.max-retries", "3"), "INTEGER", "1", "10", List.of(), "Maksimalan broj automatskih pokušaja.", "Ne utiče retroaktivno na završene stavke.");
    add(values, "performance.training-lease", "Performanse", env(environment, "ai.lifecycle.lock-lease", "PT1H"), "DURATION", "PT5M", "P1D", List.of(), "Trajanje lease-a za trening.", "Promena ne oduzima već aktivan lease.");
    add(values, "schedule.snapshot-cron", "Raspored", env(environment, "app.ai.assessment.cron", "0 15 2 * * *"), "CRON", null, null, List.of(), "Cron dnevnog snapshot-a.", "Novi termin se koristi bez restarta.");
    add(values, "schedule.training-cron", "Raspored", env(environment, "app.ai.training.cron", "0 0 3 * * SUN"), "CRON", null, null, List.of(), "Cron automatske provere i treninga.", "Nedeljna deduplikacija ostaje aktivna.");
    add(values, "schedule.time-zone", "Raspored", env(environment, "app.ai.time-zone", "Europe/Belgrade"), "TIME_ZONE", null, null, List.of(), "Vremenska zona rasporeda.", "Utiče na lokalne termine i DST.");
    long delay = environment.getProperty("ai.lifecycle.capture-delay-ms", Long.class, 60_000L);
    add(values, "schedule.capture-interval", "Raspored", Duration.ofMillis(delay).toString(), "DURATION", "PT10S", "PT1H", List.of(), "Interval capture i queue obrade.", "Kraći interval češće opterećuje bazu.");
    add(values, PAUSE_TRAINING, "Raspored", "false", "BOOLEAN", null, null, List.of(), "Pauza automatskog treninga.", "Ručni trening ostaje dostupan.");
    add(values, PAUSE_SNAPSHOTS, "Raspored", "false", "BOOLEAN", null, null, List.of(), "Pauza automatskih snapshot-a.", "Duga pauza može prekinuti buduću capture pokrivenost.");
    add(values, PAUSE_ALL, "Raspored", "false", "BOOLEAN", null, null, List.of(), "Pauza celog automatskog AI rada.", "Heartbeat i ručne administrativne komande ostaju dostupni.");
    return values;
  }

  private static void add(LinkedHashMap<String, Definition> values, String key, String group,
      String defaultValue, String type, String min, String max, List<String> allowed,
      String description, String impact) {
    values.put(key, new Definition(key, group, defaultValue, type, min, max,
        List.copyOf(allowed), description, impact));
  }

  private static String env(Environment environment, String key, String fallback) {
    return environment.getProperty(key, fallback);
  }
}
