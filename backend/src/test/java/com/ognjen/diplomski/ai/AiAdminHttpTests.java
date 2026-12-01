package com.ognjen.diplomski.ai;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.ognjen.diplomski.ai.api.admin.AiAdminController;
import com.ognjen.diplomski.ai.service.AiAdminService;
import com.ognjen.diplomski.ai.service.AiCommandService;
import com.ognjen.diplomski.ai.service.AiModelRegistryService;
import com.ognjen.diplomski.ai.service.AiSettingService;
import com.ognjen.diplomski.ai.service.AiOperationalReportService;
import com.ognjen.diplomski.ai.service.AiAdminExportService;
import com.ognjen.diplomski.ai.api.admin.AiCommandDtos;
import com.ognjen.diplomski.ai.api.admin.AiReportDtos;
import com.ognjen.diplomski.auth.*;
import com.ognjen.diplomski.config.SpringSecurityConfig;
import com.ognjen.diplomski.entity.*;
import com.ognjen.diplomski.repository.AppUserRepository;
import com.ognjen.diplomski.security.*;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.stream.Stream;

@WebMvcTest(AiAdminController.class)
@Import({SpringSecurityConfig.class, JwtAuthenticationFilter.class, JwtService.class, ApiErrorWriter.class, ApiExceptionHandler.class})
@TestPropertySource(properties={"security.jwt.secret=ai-admin-tests-only-secret-at-least-32-bytes","logging.level.root=WARN","debug=false"})
class AiAdminHttpTests {
  @Autowired MockMvc mvc;
  @Autowired JwtService jwt;
  @MockitoBean AppUserRepository users;
  @MockitoBean AiAdminService service;
  @MockitoBean AiModelRegistryService models;
  @MockitoBean AiCommandService commands;
  @MockitoBean AiSettingService settings;
  @MockitoBean AiOperationalReportService reports;
  @MockitoBean AiAdminExportService exports;

  @BeforeEach
  void exports() {
    var file = new AiReportDtos.ExportFile("test".getBytes(), "text/csv;charset=UTF-8", "test.csv");
    when(exports.jobs(any(),any(),any(),any(),anyBoolean(),anyString())).thenReturn(file);
    when(exports.model(any(),anyString())).thenReturn(file);
    when(exports.operational(any(),any(),anyString())).thenReturn(file);
  }

  @Test
  void onlyCeoWithManagePermissionCanReadAdminApi() throws Exception {
    mvc.perform(get("/api/ai/admin/status")).andExpect(status().isUnauthorized());
    for (String role : new String[]{"MANAGER","SALES_REP","BOOKKEEPER"})
      mvc.perform(get("/api/ai/admin/status").header("Authorization", token(role, true)))
          .andExpect(status().isForbidden());
    mvc.perform(get("/api/ai/admin/status").header("Authorization", token("CEO", false)))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/ai/admin/status").header("Authorization", token("CEO", true)))
        .andExpect(status().isOk());
    verify(service).status();
  }

  @Test
  void acknowledgementUsesAuthenticatedActor() throws Exception {
    mvc.perform(post("/api/ai/admin/issues/19/acknowledge").header("Authorization", token("CEO", true)))
        .andExpect(status().isOk());
    verify(service).acknowledge(eq(19L), argThat(actor -> actor.id() == 7L));
  }

  @Test
  void lifecycleCommandsRequireCeoAndPermissionAndReturnAcceptedJobs() throws Exception {
    UUID job = UUID.randomUUID();
    when(commands.training(any(), anyString())).thenReturn(new AiCommandDtos.Accepted(job,"QUEUED",false));
    var request = post("/api/ai/admin/training").header("Idempotency-Key","test-command-123");
    mvc.perform(request).andExpect(status().isUnauthorized());
    for (String role : new String[]{"MANAGER","SALES_REP","BOOKKEEPER"})
      mvc.perform(post("/api/ai/admin/training").header("Idempotency-Key","test-command-123")
          .header("Authorization",token(role,true))).andExpect(status().isForbidden());
    mvc.perform(post("/api/ai/admin/training").header("Idempotency-Key","test-command-123")
        .header("Authorization",token("CEO",false))).andExpect(status().isForbidden());
    mvc.perform(post("/api/ai/admin/training").header("Idempotency-Key","test-command-123")
        .header("Authorization",token("CEO",true))).andExpect(status().isAccepted())
        .andExpect(jsonPath("$.jobId").value(job.toString()));
  }

  @Test
  void activationRequiresReasonAndUsesAuthenticatedActor() throws Exception {
    UUID model = UUID.randomUUID(), job = UUID.randomUUID();
    when(commands.activate(eq(model),eq("Proverena odluka"),any(),eq("activate-123")))
        .thenReturn(new AiCommandDtos.Accepted(job,"QUEUED",false));
    mvc.perform(post("/api/ai/admin/models/{id}/activate",model)
        .header("Authorization",token("CEO",true)).header("Idempotency-Key","activate-123")
        .contentType("application/json").content("{\"reason\":\"\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(post("/api/ai/admin/models/{id}/activate",model)
        .header("Authorization",token("CEO",true)).header("Idempotency-Key","activate-123")
        .contentType("application/json").content("{\"reason\":\"Proverena odluka\"}"))
        .andExpect(status().isAccepted());
    verify(commands).activate(eq(model),eq("Proverena odluka"),argThat(actor -> actor.id()==7L),eq("activate-123"));
  }

  @ParameterizedTest(name="{0} {1}")
  @MethodSource("adminEndpoints")
  void everyAdminEndpointRequiresCeoAndManagePermission(String method, String path) throws Exception {
    mvc.perform(request(method,path)).andExpect(status().isUnauthorized());
    for (String role : new String[]{"MANAGER","SALES_REP","BOOKKEEPER"})
      mvc.perform(request(method,path).header("Authorization",token(role,true))).andExpect(status().isForbidden());
    mvc.perform(request(method,path).header("Authorization",token("CEO",false))).andExpect(status().isForbidden());
    mvc.perform(request(method,path).header("Authorization",token("CEO",true))).andExpect(status().isOk());
  }

  private static Stream<Arguments> adminEndpoints() {
    return Stream.of(
        Arguments.of("GET","/api/ai/admin/status"),
        Arguments.of("GET","/api/ai/admin/jobs"),
        Arguments.of("GET","/api/ai/admin/jobs/export?format=csv"),
        Arguments.of("GET","/api/ai/admin/jobs/123e4567-e89b-12d3-a456-426614174000"),
        Arguments.of("GET","/api/ai/admin/audit"),
        Arguments.of("GET","/api/ai/admin/models"),
        Arguments.of("GET","/api/ai/admin/models/123e4567-e89b-12d3-a456-426614174000"),
        Arguments.of("GET","/api/ai/admin/models/123e4567-e89b-12d3-a456-426614174000/export?format=csv"),
        Arguments.of("GET","/api/ai/admin/models/activations"),
        Arguments.of("GET","/api/ai/admin/models/compare?left=123e4567-e89b-12d3-a456-426614174000&right=123e4567-e89b-12d3-a456-426614174001&dataset=test"),
        Arguments.of("GET","/api/ai/admin/datasets"),
        Arguments.of("GET","/api/ai/admin/settings"),
        Arguments.of("GET","/api/ai/admin/settings/history"),
        Arguments.of("GET","/api/ai/admin/settings/schedule-preview"),
        Arguments.of("GET","/api/ai/admin/report?from=2026-11-01T00:00:00Z&to=2026-12-01T00:00:00Z"),
        Arguments.of("POST","/api/ai/admin/issues/19/acknowledge"));
  }

  private static MockHttpServletRequestBuilder request(String method,String path) {
    return "POST".equals(method) ? post(path) : get(path);
  }

  private String token(String role, boolean manage) {
    AppUser user = new AppUser(); user.setId(7L); user.setEmail(role.toLowerCase()+"@example.test"); user.setPasswordHash("unused");
    Role assigned = new Role(); assigned.setName(role);
    if (manage) { Permission permission = new Permission(); permission.setName(Permissions.AI_MANAGE); assigned.getPermissions().add(permission); }
    user.setRole(assigned); when(users.findByEmailIgnoreCase(user.getEmail())).thenReturn(Optional.of(user));
    return "Bearer " + jwt.generateToken(AppUserPrincipal.from(user));
  }
}
