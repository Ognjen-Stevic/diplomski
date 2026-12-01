package com.ognjen.diplomski.ai.model;

import static com.ognjen.diplomski.ai.domain.RiskTypes.*;

import com.ognjen.diplomski.ai.domain.AiEffectiveConfiguration;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import smile.base.cart.InternalNode;
import smile.base.cart.DecisionNode;
import smile.base.cart.Node;
import smile.base.cart.OrdinalNode;
import smile.base.cart.SplitRule;
import smile.classification.DecisionTree;
import smile.data.DataFrame;
import smile.data.Tuple;
import smile.data.formula.Formula;
import smile.data.vector.IntVector;

/** Smile CART, bounded complexity; no risk thresholds are disguised as a learned classifier. */
public final class DecisionTreeModel {
  private DecisionTreeModel() {}

  public record TrainingOptions(
      int minimumSelected,
      int minimumTraining,
      int minimumEvaluation,
      int minimumPerClass,
      double splitRatio,
      int outcomeDays,
      double baselineImprovement,
      double minimumRecall,
      SplitRule splitRule,
      int maximumDepth,
      int maximumNodes,
      int nodeSize,
      int minimumRelationshipDays,
      int minimumOrders90Days) {
    public static TrainingOptions defaults() {
      return new TrainingOptions(150, 90, 30, 10, 0.7, 60, 0.02, 0.4,
          SplitRule.GINI, 5, 16, 10, 90, 3);
    }

    public static TrainingOptions from(AiEffectiveConfiguration configuration) {
      return new TrainingOptions(configuration.minimumSelectedExamples(),
          configuration.minimumTrainingExamples(), configuration.minimumEvaluationExamples(),
          configuration.minimumExamplesPerClass(), configuration.chronologicalSplitRatio(),
          configuration.outcomeMaturityDays(), configuration.baselineMacroF1Improvement(),
          configuration.baselineMinimumRecall(), SplitRule.valueOf(configuration.splitRule()),
          configuration.treeMaximumDepth(), configuration.treeMaximumNodes(),
          configuration.treeNodeSize(), configuration.minimumRelationshipDays(),
          configuration.minimumOrders90Days());
    }
  }

  public record Candidate(DecisionTree tree, Evaluation evaluation) {}

  public record TraversalStep(
      String feature, double value, double threshold, String operator, String selectedBranch) {}

  public record PredictionTrace(int prediction, List<TraversalStep> traversal) {}

  public record TreeNode(
      int id,
      int depth,
      String type,
      String feature,
      Double threshold,
      Integer trueChildId,
      Integer falseChildId,
      String trueCondition,
      String falseCondition,
      Integer prediction,
      String predictionLabel) {}

  public record TreeProjection(int rootId, int nodeCount, int maxDepth, List<TreeNode> nodes) {}

  public record Prepared(
      List<Example> selected,
      List<Example> training,
      List<Example> evaluation,
      Instant evaluationStart) {}

  public record PreparationAnalysis(
      Prepared prepared,
      int[] selectedDistribution,
      int[] trainingDistribution,
      int[] evaluationDistribution,
      List<String> blockers,
      String failureReason) {}

  public static Candidate train(List<Example> input, Instant now) {
    TrainingOptions options = TrainingOptions.defaults();
    return train(prepare(input, now, options), now, options);
  }

  public static Prepared prepare(List<Example> input, Instant now) {
    return prepare(input, now, TrainingOptions.defaults());
  }

  public static Prepared prepare(List<Example> input, Instant now, TrainingOptions options) {
    PreparationAnalysis analysis = analyze(input, now, options);
    if (!analysis.blockers().isEmpty()) throw new IllegalStateException(analysis.failureReason());
    return analysis.prepared();
  }

  public static PreparationAnalysis analyze(List<Example> input, Instant now) {
    return analyze(input, now, TrainingOptions.defaults());
  }

  public static PreparationAnalysis analyze(
      List<Example> input, Instant now, TrainingOptions options) {
    var selected = new ArrayList<Example>();
    var previous = new HashMap<Long, Instant>();
    input.stream()
        .filter(e -> e.features().sufficient(options.minimumRelationshipDays(),
            options.minimumOrders90Days())
            && !e.at().plus(options.outcomeDays(), ChronoUnit.DAYS).isAfter(now))
        .sorted(Comparator.comparing(Example::at))
        .forEach(
            e -> {
              Instant last = previous.get(e.customerId());
              if (last == null || !e.at().isBefore(last.plus(options.outcomeDays(), ChronoUnit.DAYS))) {
                selected.add(e);
                previous.put(e.customerId(), e.at());
              }
            });
    int cutoffIndex = selected.isEmpty() ? 0
        : Math.min(selected.size() - 1, (int) (selected.size() * options.splitRatio()));
    Instant cutoff = selected.isEmpty() ? now : selected.get(cutoffIndex).at();
    // Purge the complete outcome window from the training/evaluation boundary.
    var train =
        selected.stream().filter(e -> e.at().plus(options.outcomeDays(), ChronoUnit.DAYS).isBefore(cutoff)).toList();
    var test = selected.stream().filter(e -> !e.at().isBefore(cutoff)).toList();
    int[] selectedDistribution = distribution(selected);
    int[] trainingDistribution = distribution(train);
    int[] evaluationDistribution = distribution(test);
    List<String> blockers = new ArrayList<>();
    if (selected.size() < options.minimumSelected())
      blockers.add("Nedostaje " + (options.minimumSelected() - selected.size()) + " sazrelih, nepreklapajućih primera.");
    if (train.size() < options.minimumTraining()) blockers.add("Nedostaje " + (options.minimumTraining() - train.size()) + " trening primera.");
    if (test.size() < options.minimumEvaluation()) blockers.add("Nedostaje " + (options.minimumEvaluation() - test.size()) + " evaluacionih primera.");
    String[] names = {"LOW", "MEDIUM", "HIGH"};
    for (int risk = 0; risk < 3; risk++) {
      if (trainingDistribution[risk] < options.minimumPerClass())
        blockers.add("Nedostaje " + (options.minimumPerClass() - trainingDistribution[risk]) + " " + names[risk]
            + " primera u trening delu.");
      if (evaluationDistribution[risk] < options.minimumPerClass())
        blockers.add("Nedostaje " + (options.minimumPerClass() - evaluationDistribution[risk]) + " " + names[risk]
            + " primera u evaluacionom delu.");
    }
    String failure = selected.size() < options.minimumSelected()
        ? "At least " + options.minimumSelected() + " mature, non-overlapping snapshots are required"
        : "Insufficient chronological coverage for configured train, evaluation and class minimums";
    return new PreparationAnalysis(
        new Prepared(List.copyOf(selected), train, test, cutoff), selectedDistribution,
        trainingDistribution, evaluationDistribution, List.copyOf(blockers), failure);
  }

  public static Candidate train(Prepared prepared, Instant now) {
    return train(prepared, now, TrainingOptions.defaults());
  }

  public static Candidate train(Prepared prepared, Instant now, TrainingOptions options) {
    var train = prepared.training();
    var test = prepared.evaluation();
    double[][] x = train.stream().map(e -> e.features().vector()).toArray(double[][]::new);
    int[] y = train.stream().mapToInt(Example::label).toArray();
    var frame = DataFrame.of(x, Features.NAMES).add(new IntVector("risk", y));
    var tree =
        DecisionTree.fit(
            Formula.lhs("risk"), frame, new DecisionTree.Options(options.splitRule(),
                options.maximumDepth(), options.maximumNodes(), options.nodeSize()));
    Metrics model = evaluate(test, e -> predict(tree, e.features()));
    Metrics baseline =
        evaluate(
            test,
            e -> e.features().recencyDays() > 60 ? 2 : e.features().recencyDays() > 30 ? 1 : 0);
    boolean eligible = model.macroF1() > baseline.macroF1() + options.baselineImprovement()
        && Arrays.stream(model.recall()).allMatch(v -> v >= options.minimumRecall());
    return new Candidate(
        tree,
        new Evaluation(
            train.size(),
            model,
            baseline,
            eligible,
            eligible
                ? "Validation gates passed; eligible for autonomous promotion review"
                : "Rejected: candidate did not satisfy configured baseline improvement and recall gates for every"
                    + " class",
            train.stream()
                .map(e -> e.at().plus(options.outcomeDays(), ChronoUnit.DAYS))
                .max(Instant::compareTo)
                .orElseThrow(),
            prepared.evaluationStart(),
            now,
            "Smile 4.4.0 CART / " + options.splitRule().name()));
  }

  private static boolean represented(List<Example> data) {
    return java.util.stream.IntStream.range(0, 3)
        .allMatch(c -> data.stream().filter(e -> e.label() == c).count() >= 10);
  }

  private static int[] distribution(List<Example> examples) {
    int[] result = new int[3];
    examples.forEach(example -> result[example.label()]++);
    return result;
  }

  public static int predict(DecisionTree tree, Features features) {
    return tree.predict(Tuple.of(tree.schema(), features.vector()));
  }

  public static List<String> path(DecisionTree tree, Features features) {
    var tuple = Tuple.of(tree.schema(), features.vector());
    var node = tree.root();
    var path = new ArrayList<String>();
    while (node instanceof InternalNode branch) {
      boolean yes = branch.branch(tuple);
      path.add(branch.toString(tree.schema(), yes));
      node = yes ? branch.trueChild() : branch.falseChild();
    }
    return List.copyOf(path);
  }

  /** Exact numeric CART traversal, checked against Smile's native prediction. */
  public static PredictionTrace trace(DecisionTree tree, Features features) {
    var tuple = Tuple.of(tree.schema(), features.vector());
    var node = tree.root();
    var traversal = new ArrayList<TraversalStep>();
    while (node instanceof InternalNode branch) {
      if (!(branch instanceof OrdinalNode ordinal))
        throw new IllegalStateException("Unsupported non-numeric Decision Tree split");
      boolean selected = ordinal.branch(tuple);
      int feature = ordinal.feature();
      double threshold = ordinalThreshold(ordinal);
      traversal.add(
          new TraversalStep(
              Features.NAMES[feature],
              features.vector()[feature],
              threshold,
              selected ? "<=" : ">",
              selected ? "TRUE" : "FALSE"));
      node = selected ? ordinal.trueChild() : ordinal.falseChild();
    }
    if (!(node instanceof DecisionNode leaf))
      throw new IllegalStateException("Decision Tree traversal did not terminate in a decision leaf");
    int nativePrediction = predict(tree, features);
    if (leaf.output() != nativePrediction)
      throw new IllegalStateException("Custom traversal disagrees with Smile native prediction");
    return new PredictionTrace(nativePrediction, List.copyOf(traversal));
  }

  /** Complete bounded numeric-tree projection. Raw Smile objects never cross the API boundary. */
  public static TreeProjection project(DecisionTree tree, int maxNodes, int maxDepth) {
    if (maxNodes < 1 || maxNodes > 1_024 || maxDepth < 0 || maxDepth > 64)
      throw new IllegalArgumentException("Invalid Decision Tree projection bounds");
    var nodes = new ArrayList<TreeNode>();
    int[] nextId = {0};
    int[] observedDepth = {0};
    int rootId = project(tree.root(), 0, maxNodes, maxDepth, nextId, observedDepth, nodes);
    nodes.sort(Comparator.comparingInt(TreeNode::id));
    return new TreeProjection(rootId, nodes.size(), observedDepth[0], List.copyOf(nodes));
  }

  private static int project(
      Node node,
      int depth,
      int maxNodes,
      int maxDepth,
      int[] nextId,
      int[] observedDepth,
      List<TreeNode> nodes) {
    if (depth > maxDepth) throw new IllegalStateException("Decision Tree exceeds depth limit");
    if (nextId[0] >= maxNodes) throw new IllegalStateException("Decision Tree exceeds node limit");
    int id = nextId[0]++;
    observedDepth[0] = Math.max(observedDepth[0], depth);
    if (node instanceof InternalNode branch) {
      if (!(branch instanceof OrdinalNode ordinal))
        throw new IllegalStateException("Unsupported non-numeric Decision Tree split");
      int featureIndex = ordinal.feature();
      if (featureIndex < 0 || featureIndex >= Features.NAMES.length)
        throw new IllegalStateException("Decision Tree references an unknown feature");
      double threshold = ordinalThreshold(ordinal);
      if (!Double.isFinite(threshold))
        throw new IllegalStateException("Decision Tree contains a non-finite threshold");
      int trueChild = project(ordinal.trueChild(), depth + 1, maxNodes, maxDepth, nextId, observedDepth, nodes);
      int falseChild = project(ordinal.falseChild(), depth + 1, maxNodes, maxDepth, nextId, observedDepth, nodes);
      nodes.add(new TreeNode(id, depth, "SPLIT", Features.NAMES[featureIndex], threshold,
          trueChild, falseChild, "<=", ">", null, null));
      return id;
    }
    if (node instanceof DecisionNode leaf) {
      int prediction = leaf.output();
      if (prediction < 0 || prediction >= 3)
        throw new IllegalStateException("Decision Tree leaf contains an unknown prediction");
      nodes.add(new TreeNode(id, depth, "LEAF", null, null, null, null, null, null,
          prediction, Level.values()[prediction].name()));
      return id;
    }
    throw new IllegalStateException("Unsupported Decision Tree node type");
  }

  private static double ordinalThreshold(OrdinalNode node) {
    try {
      var field = OrdinalNode.class.getDeclaredField("value");
      field.setAccessible(true);
      return field.getDouble(node);
    } catch (ReflectiveOperationException error) {
      throw new IllegalStateException("Cannot read Smile Decision Tree threshold", error);
    }
  }

  public static Metrics evaluate(
      List<Example> data, java.util.function.ToIntFunction<Example> prediction) {
    int[][] matrix = new int[3][3];
    int[] distribution = new int[3];
    for (var e : data) {
      matrix[e.label()][prediction.applyAsInt(e)]++;
      distribution[e.label()]++;
    }
    double[] precision = new double[3], recall = new double[3], f1 = new double[3];
    for (int c = 0; c < 3; c++) {
      int predicted = 0;
      for (int r = 0; r < 3; r++) predicted += matrix[r][c];
      precision[c] = predicted == 0 ? 0 : (double) matrix[c][c] / predicted;
      recall[c] = distribution[c] == 0 ? 0 : (double) matrix[c][c] / distribution[c];
      f1[c] =
          precision[c] + recall[c] == 0
              ? 0
              : 2 * precision[c] * recall[c] / (precision[c] + recall[c]);
    }
    return new Metrics(
        data.size(),
        matrix,
        precision,
        recall,
        f1,
        Arrays.stream(f1).average().orElse(0),
        distribution);
  }

  public static byte[] save(DecisionTree tree) throws IOException {
    return DecisionTreeArtifactCodec.serialize(tree);
  }

  public static DecisionTree load(byte[] bytes) throws IOException, ClassNotFoundException {
    return DecisionTreeArtifactCodec.deserialize(bytes);
  }
}
