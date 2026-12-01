package com.ognjen.diplomski.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.api.admin.AiAdminDtos.Page;
import com.ognjen.diplomski.ai.api.admin.AiReportDtos.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class AiAdminExportServiceTests {
  private AiOperationalReportService reports;
  private AiAdminService admin;
  private AiAdminExportService service;

  @BeforeEach
  void setUp() {
    reports = mock(AiOperationalReportService.class);
    admin = mock(AiAdminService.class);
    service = new AiAdminExportService(reports, admin, mock(AiModelRegistryService.class));
  }

  @Test
  void csvIsUtf8AndNeutralizesSpreadsheetFormulas() {
    Instant from = Instant.parse("2026-11-01T00:00:00Z");
    Instant to = Instant.parse("2026-12-01T00:00:00Z");
    when(reports.report(from, to)).thenReturn(report(from, to, "=HYPERLINK(\"bad\")"));

    ExportFile file = service.operational(from, to, "csv");
    String content = new String(file.content(), StandardCharsets.UTF_8);

    assertTrue(content.startsWith("\uFEFF"));
    assertTrue(content.contains("'=HYPERLINK"));
    assertEquals("text/csv;charset=UTF-8", file.contentType());
  }

  @Test
  void pdfEmbedsUnicodeFontForSerbianLatinText() {
    Instant from = Instant.parse("2026-11-01T00:00:00Z");
    Instant to = Instant.parse("2026-12-01T00:00:00Z");
    when(reports.report(from, to)).thenReturn(report(from, to, "Čačak — kupac"));

    ExportFile file = service.operational(from, to, "pdf");

    assertEquals("application/pdf", file.contentType());
    assertEquals("%PDF", new String(file.content(), 0, 4, StandardCharsets.US_ASCII));
  }

  @Test
  void jobExportRejectsMoreThanTheBoundedLimit() {
    when(admin.jobs(any(), any(), any(), any(), eq(0), eq(100), anyBoolean()))
        .thenReturn(new Page<>(List.of(), 10_001, 101, 0, 100));

    assertThrows(ResponseStatusException.class,
        () -> service.jobs(null, null, null, null, true, "csv"));
  }

  private static OperationalReport report(Instant from, Instant to, String customerName) {
    return new OperationalReport(from, to, to, "[from,to)",
        new Counts(1, 1, 0, 0, 0, 0, 0, 0), List.of(), List.of(),
        List.of(new HighRiskTransition(1, customerName, from, "MEDIUM", null, "V001",
            "PRODUCTION", false, null, null)), List.of("Istorija je ograničena."));
  }
}
