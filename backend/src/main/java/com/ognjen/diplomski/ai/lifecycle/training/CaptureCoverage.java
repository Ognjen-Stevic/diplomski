package com.ognjen.diplomski.ai.lifecycle.training;

import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Verifies that capture runs continuously cover a snapshot's outcome window. */
public final class CaptureCoverage {
  private CaptureCoverage() {}

  public static boolean covers(Instant snapshot, List<Instant> captures) {
    return covers(snapshot, captures, 60, Duration.ofHours(36));
  }

  public static boolean covers(
      Instant snapshot, List<Instant> captures, int outcomeDays, Duration maximumGap) {
    Instant end = snapshot.plus(outcomeDays, ChronoUnit.DAYS), previous = snapshot;
    for (Instant capture : captures) {
      if (!capture.isAfter(snapshot) || capture.isAfter(end)) continue;
      if (capture.isAfter(previous.plus(maximumGap))) return false;
      previous = capture;
    }
    return !previous.isBefore(end.minus(maximumGap));
  }
}
