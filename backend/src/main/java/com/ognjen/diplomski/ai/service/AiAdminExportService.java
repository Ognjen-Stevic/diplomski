package com.ognjen.diplomski.ai.service;

import static com.ognjen.diplomski.ai.api.admin.AiReportDtos.*;

import com.ognjen.diplomski.ai.api.admin.AiAdminDtos.Job;
import com.ognjen.diplomski.ai.api.admin.AiModelDtos.MetricSet;
import com.ognjen.diplomski.ai.api.admin.AiModelDtos.ModelDetail;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** CSV/PDF exports with bounded reads, UTF-8, Unicode PDF text and spreadsheet hardening. */
@Service
public class AiAdminExportService {
  private static final int MAX_JOB_EXPORT = 10_000;
  private static final String FONT = "/fonts/NotoSans-Regular.ttf";
  private static final DateTimeFormatter FILE_DATE =
      DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
  private final AiOperationalReportService reports;
  private final AiAdminService admin;
  private final AiModelRegistryService models;

  public AiAdminExportService(
      AiOperationalReportService reports, AiAdminService admin, AiModelRegistryService models) {
    this.reports = reports;
    this.admin = admin;
    this.models = models;
  }

  public ExportFile operational(Instant from, Instant to, String format) {
    OperationalReport report = reports.report(from, to);
    String normalized = exportFormat(format);
    String base = "ai-operativni-izvestaj-" + FILE_DATE.format(from) + "-" + FILE_DATE.format(to);
    if ("csv".equals(normalized)) return csvFile(base, operationalCsv(report));
    return pdfFile(base, "AI operativni izveštaj", operationalLines(report));
  }

  public ExportFile jobs(
      String type, String status, Instant from, Instant to, boolean groupCapture, String format) {
    if (from != null || to != null) AiOperationalReportService.validatePeriod(from, to);
    List<Job> rows = new ArrayList<>();
    int page = 0;
    while (true) {
      var result = admin.jobs(type, status, from, to, page, 100, groupCapture);
      if (result.totalElements() > MAX_JOB_EXPORT)
        throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
            "Izvoz poslova je ograničen na " + MAX_JOB_EXPORT + " zapisa. Suzite filtere.");
      rows.addAll(result.content());
      if (page + 1 >= result.totalPages()) break;
      page++;
    }
    String normalized = exportFormat(format);
    String base = "ai-poslovi-" + FILE_DATE.format(Instant.now());
    if ("csv".equals(normalized)) return csvFile(base, jobsCsv(rows));
    List<String> lines = new ArrayList<>();
    lines.add("Ukupno zapisa: " + rows.size());
    for (Job job : rows) lines.add(String.join(" | ", value(job.startedAt()), value(job.type()),
        value(job.status()), value(job.outcome()), value(job.error())));
    return pdfFile(base, "Istorija AI poslova", lines);
  }

  public ExportFile model(UUID id, String format) {
    ModelDetail detail = models.model(id);
    String normalized = exportFormat(format);
    String base = "ai-model-" + safeFilename(detail.model().version());
    if ("csv".equals(normalized)) return csvFile(base, modelCsv(detail));
    return pdfFile(base, "Metrike AI modela " + detail.model().version(), modelLines(detail));
  }

  private static List<List<?>> operationalCsv(OperationalReport report) {
    List<List<?>> rows = new ArrayList<>();
    rows.add(List.of("AI OPERATIVNI IZVEŠTAJ"));
    rows.add(List.of("Od", report.from(), "Do", report.to(), "Generisano", report.generatedAt()));
    rows.add(List.of("Semantika", report.intervalSemantics()));
    rows.add(List.of());
    rows.add(List.of("Metrika", "Vrednost"));
    rows.add(List.of("Obrađena trebovanja", report.counts().processedRequisitions()));
    rows.add(List.of("Generisane procene", report.counts().generatedAssessments()));
    rows.add(List.of("Operativne greške", report.counts().operationalErrors()));
    rows.add(List.of("Ponovni pokušaji", report.counts().retryAttempts()));
    rows.add(List.of("Pokušaji treninga", report.counts().trainingAttempts()));
    rows.add(List.of("Promovisani modeli", report.counts().promotedModels()));
    rows.add(List.of("Odbijeni modeli", report.counts().rejectedModels()));
    rows.add(List.of("Zadržan aktivni model", report.counts().keptActiveModels()));
    rows.add(List.of());
    rows.add(List.of("ODLUKE TRENINGA"));
    rows.add(List.of("Početak", "Status", "Model", "Odluka", "Ishod", "Otisak skupa"));
    for (TrainingDecision item : report.trainingDecisions()) rows.add(List.of(
        value(item.startedAt()), value(item.status()), value(item.modelVersion()),
        value(item.promotionDecision()), value(item.outcome()), value(item.datasetFingerprint())));
    rows.add(List.of());
    rows.add(List.of("TREND RIZIKA PO MODELU"));
    rows.add(List.of("Datum UTC", "Model", "Poreklo", "LOW", "MEDIUM", "HIGH", "Bez predikcije / nedovoljno"));
    for (RiskTrend item : report.riskTrend()) rows.add(List.of(item.date(), value(item.modelVersion()),
        value(item.provenance()), item.low(), item.medium(), item.high(), item.unavailableOrInsufficient()));
    rows.add(List.of());
    rows.add(List.of("NOVI HIGH RIZIK"));
    rows.add(List.of("Kupac", "Vreme", "Prethodni rizik", "Model", "Kontakt evidentiran", "Poslednja aktivnost"));
    for (HighRiskTransition item : report.highRiskTransitions()) rows.add(List.of(
        item.customerName(), item.assessedAt(), value(item.previousLevel()), item.modelVersion(),
        item.contactRecorded() ? "DA" : "NE", value(item.latestActivityType())));
    rows.add(List.of());
    rows.add(List.of("OGRANIČENJA ISTORIJE"));
    for (String limitation : report.historicalLimitations()) rows.add(List.of(limitation));
    return rows;
  }

  private static List<String> operationalLines(OperationalReport report) {
    List<String> lines = new ArrayList<>();
    lines.add("Period: " + report.from() + " – " + report.to());
    lines.add(report.intervalSemantics());
    lines.add("Obrađena trebovanja: " + report.counts().processedRequisitions());
    lines.add("Generisane procene: " + report.counts().generatedAssessments());
    lines.add("Operativne greške: " + report.counts().operationalErrors());
    lines.add("Ponovni pokušaji: " + report.counts().retryAttempts());
    lines.add("Pokušaji treninga: " + report.counts().trainingAttempts());
    lines.add("Promovisani / odbijeni / zadržani: " + report.counts().promotedModels() + " / "
        + report.counts().rejectedModels() + " / " + report.counts().keptActiveModels());
    lines.add("");
    lines.add("Odluke treninga");
    for (TrainingDecision item : report.trainingDecisions()) lines.add(
        item.startedAt() + " | " + value(item.status()) + " | " + value(item.modelVersion())
            + " | " + value(item.promotionDecision()) + " | " + value(item.outcome()));
    lines.add("");
    lines.add("Trend rizika odvojeno po modelu");
    for (RiskTrend item : report.riskTrend()) lines.add(item.date() + " | " + item.modelVersion()
        + " | LOW " + item.low() + " | MEDIUM " + item.medium() + " | HIGH " + item.high()
        + " | Bez predikcije/nedovoljno " + item.unavailableOrInsufficient());
    lines.add("");
    lines.add("Kupci koji su prešli u HIGH");
    for (HighRiskTransition item : report.highRiskTransitions()) lines.add(item.assessedAt() + " | "
        + item.customerName() + " | model " + item.modelVersion() + " | kontakt "
        + (item.contactRecorded() ? "DA" : "NE"));
    lines.add("");
    lines.addAll(report.historicalLimitations());
    return lines;
  }

  private static List<List<?>> jobsCsv(List<Job> jobs) {
    List<List<?>> rows = new ArrayList<>();
    rows.add(List.of("ID", "Tip", "Status", "Početak", "Završetak", "Trajanje ms", "Ishod",
        "Greška", "Broj izvršenja", "Uspešno", "Neuspešno", "Okidač", "Actor ID"));
    for (Job job : jobs) rows.add(List.of(value(job.id()), value(job.type()), value(job.status()),
        value(job.startedAt()), value(job.completedAt()), value(job.durationMs()), value(job.outcome()),
        value(job.error()), job.executionCount(), job.successfulCount(), job.unsuccessfulCount(),
        value(job.triggerType()), value(job.actorId())));
    return rows;
  }

  private static List<List<?>> modelCsv(ModelDetail detail) {
    List<List<?>> rows = new ArrayList<>();
    rows.add(List.of("Model", detail.model().version()));
    rows.add(List.of("Treniran", detail.model().trainedAt()));
    rows.add(List.of("Poreklo", detail.model().provenance()));
    rows.add(List.of("Aktivan", detail.model().active()));
    rows.add(List.of("Eligible", detail.model().eligible()));
    rows.add(List.of("Odluka", value(detail.model().promotionDecision())));
    rows.add(List.of("Razlog", value(detail.model().promotionReason())));
    addMetrics(rows, "Model", detail.evaluation() == null ? null : detail.evaluation().model());
    addMetrics(rows, "Osnovni model", detail.evaluation() == null ? null : detail.evaluation().baseline());
    addMetrics(rows, "Tada aktivni model", detail.incumbentMetrics());
    return rows;
  }

  private static List<String> modelLines(ModelDetail detail) {
    List<String> lines = new ArrayList<>();
    lines.add("Treniran: " + detail.model().trainedAt());
    lines.add("Poreklo: " + detail.model().provenance());
    lines.add("Aktivan: " + (detail.model().active() ? "DA" : "NE"));
    lines.add("Odluka: " + value(detail.model().promotionDecision()));
    lines.add("Razlog: " + value(detail.model().promotionReason()));
    appendMetricLines(lines, "Model", detail.evaluation() == null ? null : detail.evaluation().model());
    appendMetricLines(lines, "Osnovni model", detail.evaluation() == null ? null : detail.evaluation().baseline());
    appendMetricLines(lines, "Tada aktivni model", detail.incumbentMetrics());
    lines.addAll(detail.unavailableInformation());
    return lines;
  }

  private static void addMetrics(List<List<?>> rows, String title, MetricSet metrics) {
    rows.add(List.of());
    rows.add(List.of(title));
    if (metrics == null) { rows.add(List.of("Nije dostupno")); return; }
    rows.add(List.of("Broj primera", metrics.count()));
    rows.add(List.of("Macro-F1", metrics.macroF1()));
    rows.add(List.of("Klasa", "Preciznost", "Odziv", "F1", "Broj"));
    String[] classes = {"LOW", "MEDIUM", "HIGH"};
    for (int i = 0; i < classes.length; i++) rows.add(List.of(classes[i], metrics.precision()[i],
        metrics.recall()[i], metrics.f1()[i], metrics.distribution()[i]));
    rows.add(List.of("Matrica zabune"));
    for (int[] row : metrics.confusion()) rows.add(List.of(row[0], row[1], row[2]));
  }

  private static void appendMetricLines(List<String> lines, String title, MetricSet metrics) {
    lines.add(""); lines.add(title);
    if (metrics == null) { lines.add("Metrike nisu dostupne."); return; }
    lines.add("Broj primera: " + metrics.count() + ", macro-F1: " + metrics.macroF1());
    String[] classes = {"LOW", "MEDIUM", "HIGH"};
    for (int i = 0; i < classes.length; i++) lines.add(classes[i] + " — preciznost "
        + metrics.precision()[i] + ", odziv " + metrics.recall()[i] + ", F1 " + metrics.f1()[i]);
  }

  private static ExportFile csvFile(String base, List<List<?>> rows) {
    StringBuilder output = new StringBuilder("\uFEFF");
    for (List<?> row : rows) {
      for (int i = 0; i < row.size(); i++) {
        if (i > 0) output.append(',');
        output.append(csvCell(value(row.get(i))));
      }
      output.append("\r\n");
    }
    return new ExportFile(output.toString().getBytes(StandardCharsets.UTF_8),
        "text/csv;charset=UTF-8", base + ".csv");
  }

  private static ExportFile pdfFile(String base, String title, List<String> lines) {
    try (PDDocument document = new PDDocument();
         InputStream fontStream = AiAdminExportService.class.getResourceAsStream(FONT)) {
      if (fontStream == null) throw new IllegalStateException("PDF font resource is missing");
      PDFont font = PDType0Font.load(document, fontStream);
      PdfTextWriter writer = new PdfTextWriter(document, font);
      writer.line(title, 16);
      writer.space();
      for (String line : lines) writer.line(line, 9);
      writer.close();
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      document.save(output);
      return new ExportFile(output.toByteArray(), "application/pdf", base + ".pdf");
    } catch (IOException error) {
      throw new UncheckedIOException("PDF izvoz nije moguće napraviti", error);
    }
  }

  private static String exportFormat(String value) {
    String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    if (!normalized.equals("csv") && !normalized.equals("pdf"))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "format mora biti csv ili pdf.");
    return normalized;
  }

  private static String csvCell(String input) {
    String value = input == null ? "" : input;
    if (!value.isEmpty() && ("=+-@\t\r".indexOf(value.charAt(0)) >= 0)) value = "'" + value;
    return '"' + value.replace("\"", "\"\"") + '"';
  }

  private static String value(Object value) { return value == null ? "" : value.toString(); }
  private static String safeFilename(String value) { return value.replaceAll("[^A-Za-z0-9._-]", "_"); }

  private static final class PdfTextWriter implements AutoCloseable {
    private static final float MARGIN = 42;
    private static final float BOTTOM = 42;
    private final PDDocument document;
    private final PDFont font;
    private PDPageContentStream content;
    private float y;

    private PdfTextWriter(PDDocument document, PDFont font) throws IOException {
      this.document = document; this.font = font; newPage();
    }

    private void newPage() throws IOException {
      if (content != null) content.close();
      PDPage page = new PDPage(PDRectangle.A4);
      document.addPage(page);
      content = new PDPageContentStream(document, page);
      y = page.getMediaBox().getHeight() - MARGIN;
    }

    private void line(String value, float size) throws IOException {
      for (String wrapped : wrap(value == null ? "" : value, size)) {
        if (y - size - 4 < BOTTOM) newPage();
        content.beginText(); content.setFont(font, size); content.newLineAtOffset(MARGIN, y);
        content.showText(wrapped); content.endText(); y -= size + 4;
      }
    }

    private List<String> wrap(String text, float size) throws IOException {
      if (text.isBlank()) return List.of("");
      float width = PDRectangle.A4.getWidth() - 2 * MARGIN;
      List<String> result = new ArrayList<>(); StringBuilder line = new StringBuilder();
      for (String word : text.replaceAll("\\s+", " ").trim().split(" ")) {
        String candidate = line.isEmpty() ? word : line + " " + word;
        if (font.getStringWidth(candidate) / 1000 * size <= width) {
          line.setLength(0); line.append(candidate);
        } else {
          if (!line.isEmpty()) result.add(line.toString());
          line.setLength(0); line.append(word);
        }
      }
      if (!line.isEmpty()) result.add(line.toString());
      return result;
    }

    private void space() { y -= 8; }
    @Override public void close() throws IOException { if (content != null) content.close(); }
  }
}
