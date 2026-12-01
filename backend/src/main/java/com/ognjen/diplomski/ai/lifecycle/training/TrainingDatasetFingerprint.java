package com.ognjen.diplomski.ai.lifecycle.training;

import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.nio.charset.StandardCharsets;

/** Creates a stable identity for the exact train/evaluation dataset split. */
public final class TrainingDatasetFingerprint {
  private TrainingDatasetFingerprint() {}

  public static String create(DecisionTreeModel.Prepared prepared) {
    return create(prepared, Map.of());
  }

  public static String create(
      DecisionTreeModel.Prepared prepared, Map<String, String> effectiveSettings) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      var training = new HashSet<>(prepared.training());
      for (var example : prepared.selected()) {
        digest.update((byte) (training.contains(example) ? 1 : 2));
        digest.update(ByteBuffer.allocate(8).putLong(example.customerId()).array());
        digest.update(ByteBuffer.allocate(8).putLong(example.at().toEpochMilli()).array());
        digest.update(ByteBuffer.allocate(4).putInt(example.label()).array());
        for (double value : example.features().vector())
          digest.update(ByteBuffer.allocate(8).putLong(Double.doubleToLongBits(value)).array());
      }
      digest.update(ByteBuffer.allocate(8).putLong(prepared.evaluationStart().toEpochMilli()).array());
      effectiveSettings.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
        digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(entry.getValue().getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
      });
      return HexFormat.of().formatHex(digest.digest());
    } catch (Exception error) {
      throw new IllegalStateException("Could not fingerprint AI training dataset", error);
    }
  }
}
