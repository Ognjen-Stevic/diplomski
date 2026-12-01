package com.ognjen.diplomski.ai.api.admin;

import com.ognjen.diplomski.ai.service.AiAdminService;
import com.ognjen.diplomski.ai.service.AiCommandService;
import com.ognjen.diplomski.ai.service.AiModelRegistryService;
import com.ognjen.diplomski.ai.service.AiOperationalReportService;
import com.ognjen.diplomski.ai.service.AiAdminExportService;
import com.ognjen.diplomski.ai.service.AiSettingService;
import com.ognjen.diplomski.security.AppUserPrincipal;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ai/admin")
@PreAuthorize("hasRole('CEO') and hasAuthority('ai.manage')")
public class AiAdminController {
  private final AiAdminService service;
  private final AiModelRegistryService models;
  private final AiCommandService commands;
  private final AiSettingService settings;
  private final AiOperationalReportService reports;
  private final AiAdminExportService exports;
  public AiAdminController(
      AiAdminService service, AiModelRegistryService models, AiCommandService commands,
      AiSettingService settings, AiOperationalReportService reports, AiAdminExportService exports) {
    this.service = service;
    this.models = models;
    this.commands = commands;
    this.settings = settings;
    this.reports = reports;
    this.exports = exports;
  }

  @GetMapping("/status")
  public AiAdminDtos.Status status() { return service.status(); }

  @GetMapping("/jobs")
  public AiAdminDtos.Page<AiAdminDtos.Job> jobs(
      @RequestParam(required=false) String type,
      @RequestParam(required=false) String status,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="20") int size,
      @RequestParam(defaultValue="true") boolean groupCapture) {
    return service.jobs(type,status,from,to,page,size,groupCapture);
  }

  @GetMapping("/jobs/{id}")
  public AiAdminDtos.Job job(@PathVariable UUID id) { return service.job(id); }

  @GetMapping("/jobs/export")
  public ResponseEntity<byte[]> exportJobs(
      @RequestParam(required=false) String type,
      @RequestParam(required=false) String status,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="true") boolean groupCapture,
      @RequestParam String format) {
    return file(exports.jobs(type, status, from, to, groupCapture, format));
  }

  @GetMapping("/audit")
  public AiAdminDtos.AuditPage audit(
      @RequestParam(required=false) String event,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="20") int size) {
    return service.audit(event,from,to,page,size);
  }

  @PostMapping("/issues/{id}/acknowledge")
  public AiAdminDtos.Issue acknowledge(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor) {
    return service.acknowledge(id,actor);
  }

  @PostMapping("/training")
  public ResponseEntity<AiCommandDtos.Accepted> training(
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return ResponseEntity.accepted().body(commands.training(actor, idempotencyKey));
  }

  @PostMapping("/training/eligibility")
  public AiCommandDtos.EligibilityPreview eligibility(
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return commands.eligibility(actor);
  }

  @GetMapping("/models")
  public AiAdminDtos.Page<AiModelDtos.ModelSummary> models(
      @RequestParam(required=false) String search,
      @RequestParam(required=false) String provenance,
      @RequestParam(required=false) Boolean active,
      @RequestParam(required=false) Boolean eligible,
      @RequestParam(required=false) String decision,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="20") int size) {
    return models.models(search,provenance,active,eligible,decision,page,size);
  }

  @GetMapping("/models/compare")
  public AiModelDtos.Comparison compare(
      @RequestParam UUID left,
      @RequestParam UUID right,
      @RequestParam String dataset) {
    return models.compare(left,right,dataset);
  }

  @PostMapping("/models/{id}/activate")
  public ResponseEntity<AiCommandDtos.Accepted> activate(
      @PathVariable UUID id,
      @Valid @RequestBody AiCommandDtos.ReasonRequest request,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return ResponseEntity.accepted().body(commands.activate(id, request.reason(), actor, idempotencyKey));
  }

  @PostMapping("/models/rollback")
  public ResponseEntity<AiCommandDtos.Accepted> rollback(
      @Valid @RequestBody AiCommandDtos.ReasonRequest request,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return ResponseEntity.accepted().body(commands.rollback(request.reason(), actor, idempotencyKey));
  }

  @PostMapping("/assessments/refresh")
  public ResponseEntity<AiCommandDtos.Accepted> refresh(
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return ResponseEntity.accepted().body(commands.refresh(actor, idempotencyKey));
  }

  @PostMapping("/queues/retry")
  public ResponseEntity<AiCommandDtos.Accepted> retry(
      @Valid @RequestBody AiCommandDtos.RetryRequest request,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return ResponseEntity.accepted().body(
        commands.retry(request.scope(), request.reason(), actor, idempotencyKey));
  }

  @GetMapping("/models/activations")
  public AiAdminDtos.Page<AiModelDtos.Activation> activations(
      @RequestParam(required=false) UUID modelId,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="20") int size) {
    return models.activations(modelId,from,to,page,size);
  }

  @GetMapping("/models/{id}")
  public AiModelDtos.ModelDetail model(@PathVariable UUID id) { return models.model(id); }

  @GetMapping("/models/{id}/export")
  public ResponseEntity<byte[]> exportModel(
      @PathVariable UUID id, @RequestParam String format) {
    return file(exports.model(id, format));
  }

  @GetMapping("/datasets")
  public AiAdminDtos.Page<AiModelDtos.DatasetSummary> datasets(
      @RequestParam(required=false) String status,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="20") int size) {
    return models.datasets(status,from,to,page,size);
  }

  @GetMapping("/settings")
  public java.util.List<AiSettingDtos.Setting> settings() {
    return settings.settings();
  }

  @PutMapping("/settings/{key}")
  public AiSettingDtos.Setting updateSetting(
      @PathVariable String key,
      @Valid @RequestBody AiSettingDtos.UpdateRequest request,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return settings.update(key, request, actor);
  }

  @PostMapping("/settings/{key}/reset")
  public AiSettingDtos.Setting resetSetting(
      @PathVariable String key,
      @Valid @RequestBody AiSettingDtos.ReasonRequest request,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return settings.reset(key, request.reason(), actor);
  }

  @GetMapping("/settings/history")
  public java.util.List<AiSettingDtos.History> settingHistory(
      @RequestParam(required=false) String key,
      @RequestParam(defaultValue="0") int page,
      @RequestParam(defaultValue="50") int size) {
    return settings.history(key, page, size);
  }

  @GetMapping("/settings/schedule-preview")
  public AiSettingDtos.SchedulePreview schedulePreview() {
    return settings.schedulePreview(Instant.now());
  }

  @PostMapping("/runtime/{scope}")
  public AiSettingDtos.Setting runtimePause(
      @PathVariable String scope,
      @Valid @RequestBody AiSettingDtos.PauseRequest request,
      @AuthenticationPrincipal AppUserPrincipal actor) {
    return settings.pause(scope, request.paused(), request.reason(), actor);
  }

  @GetMapping("/report")
  public ResponseEntity<?> report(
      @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant from,
      @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) Instant to,
      @RequestParam(defaultValue="json") String format) {
    if ("json".equalsIgnoreCase(format)) return ResponseEntity.ok(reports.report(from, to));
    return file(exports.operational(from, to, format));
  }

  private static ResponseEntity<byte[]> file(AiReportDtos.ExportFile export) {
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(export.contentType()))
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment()
                .filename(export.filename(), java.nio.charset.StandardCharsets.UTF_8)
                .build().toString())
        .contentLength(export.content().length)
        .body(export.content());
  }
}
