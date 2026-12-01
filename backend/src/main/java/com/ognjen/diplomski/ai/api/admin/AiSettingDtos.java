package com.ognjen.diplomski.ai.api.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

public final class AiSettingDtos {
  private AiSettingDtos() {}

  public record Setting(
      String key,
      String group,
      String currentValue,
      String defaultValue,
      String dataType,
      String minimum,
      String maximum,
      List<String> allowedValues,
      String description,
      String impact,
      Instant updatedAt,
      Long updatedBy,
      String updatedByName,
      long version,
      boolean overridden) {}

  public record UpdateRequest(
      @NotBlank @Size(max = 200) String value,
      @NotBlank @Size(max = 500) String reason,
      Long expectedVersion) {}

  public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {}

  public record PauseRequest(boolean paused, @NotBlank @Size(max = 500) String reason) {}

  public record History(
      long id,
      String key,
      String oldValue,
      String newValue,
      String action,
      String reason,
      Instant changedAt,
      Long actorId,
      String actorName) {}

  public record SchedulePreview(
      String timeZone,
      Instant nextSnapshotAt,
      Instant nextTrainingAt,
      boolean automaticProcessingPaused,
      boolean snapshotsPaused,
      boolean trainingPaused) {}
}
