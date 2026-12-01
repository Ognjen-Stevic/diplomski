package com.ognjen.diplomski.ai.api.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class AiCommandDtos {
  private AiCommandDtos() {}

  public record Accepted(UUID jobId, String status, boolean reused) {}

  public record ReasonRequest(
      @NotBlank(message = "Razlog je obavezan.")
      @Size(max = 500, message = "Razlog može imati najviše 500 znakova.")
      String reason) {}

  public record RetryRequest(
      @NotBlank(message = "Opseg reda je obavezan.")
      @Pattern(regexp = "OUTBOX|ASSESSMENT|ALL", message = "Nepoznat opseg reda.")
      String scope,
      @NotBlank(message = "Razlog je obavezan.")
      @Size(max = 500, message = "Razlog može imati najviše 500 znakova.")
      String reason) {}

  public record ClassReadiness(String riskClass, int available, int required, int deficit) {}

  public record EligibilityPreview(
      boolean eligible,
      int requiredExamples,
      int availableExamples,
      int trainingExamples,
      int evaluationExamples,
      List<ClassReadiness> totalClasses,
      List<ClassReadiness> trainingClasses,
      List<ClassReadiness> evaluationClasses,
      List<String> blockers,
      String explanation) {}
}
