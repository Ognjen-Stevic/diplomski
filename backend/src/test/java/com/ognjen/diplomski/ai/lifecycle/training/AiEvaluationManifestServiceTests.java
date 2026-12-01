package com.ognjen.diplomski.ai.lifecycle.training;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ognjen.diplomski.ai.model.DecisionTreeModel;
import com.ognjen.diplomski.ai.persistence.RiskStore;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class AiEvaluationManifestServiceTests {
  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void persistsExactPartitionsWithoutCustomerIdentifiers() {
    RiskStore store = mock(RiskStore.class);
    JdbcTemplate db = mock(JdbcTemplate.class);
    ObjectMapper json = new ObjectMapper();
    when(store.db()).thenReturn(db);
    when(store.json(any())).thenAnswer(call -> json.writeValueAsString(call.getArgument(0)));
    var training = List.of(example(41, 0), example(42, 1));
    var evaluation = List.of(example(91, 2));
    var selected = new ArrayList<Example>(training); selected.addAll(evaluation);
    var prepared = new DecisionTreeModel.Prepared(selected, training, evaluation,
        evaluation.getFirst().at());
    when(db.queryForObject(contains("ai_training_dataset_example"), eq(Long.class),
        eq("fingerprint"))).thenReturn(3L);

    new AiEvaluationManifestService(store).persist("fingerprint", prepared);

    ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass((Class) List.class);
    verify(db).batchUpdate(contains("insert into ai_training_dataset_example"), rows.capture());
    assertEquals(3, rows.getValue().size());
    assertEquals(6, rows.getValue().getFirst().length);
    assertEquals("TRAINING", rows.getValue().getFirst()[3]);
    assertEquals("EVALUATION", rows.getValue().getLast()[3]);
    assertFalse(rows.getValue().stream().anyMatch(row -> Arrays.asList(row).contains(41L)));
    verify(db).update(contains("evaluation_manifest_complete=true"), eq("fingerprint"));
  }

  private static Example example(long customerId, int label) {
    return new Example(customerId, Instant.parse("2026-01-0" + (label + 1) + "T00:00:00Z"),
        new Features(5 + label, 7, 5, 10, 15, 100 + label, 80, 400), label);
  }
}
