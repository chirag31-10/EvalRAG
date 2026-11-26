package com.evalrag.eval.service;

import com.evalrag.document.service.HashService;
import com.evalrag.eval.model.*;
import com.evalrag.eval.repository.*;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.service.RetrievalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Profile("eval")
@Service
public class RetrievalEvaluationRunner {

    private static final String LABELS = """
            SELECT d.content_hash, c.id AS chunk_id, c.chunk_index
            FROM documents d JOIN document_chunks c ON c.document_id = d.id
            WHERE d.status = 'READY' AND d.content_hash IN (:hashes)
            """;

    private final RetrievalService retrieval;
    private final HashService hashes;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final EvalDatasetRepository datasets;
    private final EvalQueryRepository queries;
    private final EvalRunRepository runs;
    private final EvalRunResultRepository results;
    private final GenerationScorer generation;
    private final Fixture fixture;
    private final String fixtureHash;
    private final OwaspEvaluationFixture owasp;
    private final Path owaspPath;

    public RetrievalEvaluationRunner(RetrievalService retrieval, HashService hashes,
                                     NamedParameterJdbcTemplate jdbc, TransactionTemplate transactions,
                                     EvalDatasetRepository datasets, EvalQueryRepository queries,
                                     EvalRunRepository runs, EvalRunResultRepository results,
                                     GenerationScorer generation, ObjectMapper mapper,
                                     @Value("${evalrag.eval.fixture:classpath:eval/backend-smoke-v2.json}") Resource resource,
                                     OwaspEvaluationFixture owasp,
                                     @Value("${evalrag.eval.owasp-fixture:src/test/resources/eval/golden_dataset.json}") String owaspPath) throws IOException {
        this.retrieval = retrieval;
        this.hashes = hashes;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.datasets = datasets;
        this.queries = queries;
        this.runs = runs;
        this.results = results;
        this.generation = generation;
        this.owasp = owasp;
        this.owaspPath = Path.of(owaspPath);
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        this.fixture = mapper.readValue(json, Fixture.class);
        this.fixtureHash = hashes.sha256(json);
    }

    public Comparison run(int topK, UUID baselineComparisonId, RetrievalRegressionGate gate,
                          boolean scoreGeneration) {
        return runDataset(topK, baselineComparisonId, gate, scoreGeneration, this::smokeDataset);
    }

    public Comparison runOwasp(int topK, UUID baselineComparisonId, RetrievalRegressionGate gate,
                               boolean scoreGeneration) {
        return runDataset(topK, baselineComparisonId, gate, scoreGeneration, this::owaspDataset);
    }

    private RunDataset smokeDataset() {
        var labels = resolveLabels();
        var cases = fixture.queries().stream().map(query -> new RunQuery(query.query(), query.type(), null,
                query.relevantDocuments().stream().map(key -> Set.of(labels.get(key))).toList(),
                query.expectedAnswer())).toList();
        return new RunDataset(fixture.name(), datasetName(labels), fixture.description(), null, cases);
    }

    private RunDataset owaspDataset() {
        var snapshot = owasp.load(owaspPath);
        var cases = snapshot.cases().stream().map(query -> new RunQuery(query.question(), query.type(), query.split(),
                query.evidence(), null)).toList();
        return new RunDataset(OwaspEvaluationFixture.NAME, OwaspEvaluationFixture.NAME + ":" + snapshot.hash(),
                snapshot.description(), snapshot.documents(), cases);
    }

    private Comparison runDataset(int topK, UUID baselineComparisonId, RetrievalRegressionGate gate,
                                   boolean scoreGeneration, java.util.function.Supplier<RunDataset> resolve) {
        var dataset = resolve.get();
        var baseline = loadBaseline(baselineComparisonId, topK, dataset.snapshotName(), gate);
        var strategies = RetrievalStrategy.values();
        var observations = new EnumMap<RetrievalStrategy, List<RetrievalMetrics.Observation>>(RetrievalStrategy.class);
        Set<Integer> sample = scoreGeneration ? generationSample(dataset.cases()) : Set.of();
        var contexts = new EnumMap<RetrievalStrategy, Map<Integer, List<SearchHit>>>(RetrievalStrategy.class);
        for (var strategy : strategies) {
            observations.put(strategy, new ArrayList<>());
            contexts.put(strategy, new LinkedHashMap<>());
        }
        Map<RetrievalStrategy, Map<Integer, GenerationScorer.Trial>> judgments;

        try {
            for (int i = 0; i < dataset.cases().size(); i++) {
                var query = dataset.cases().get(i);
                for (int offset = 0; offset < strategies.length; offset++) {
                    var strategy = strategies[(i + offset) % strategies.length];
                    long start = System.nanoTime();
                    var hits = dataset.documents() == null ? retrieval.search(query.query(), topK, strategy)
                            : retrieval.search(query.query(), topK, strategy, dataset.documents());
                    int ms = Math.toIntExact(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                    var retrieved = hits.stream().map(SearchHit::chunkId).toList();
                    observations.get(strategy).add(RetrievalMetrics.scoreGroups(query.evidence(), retrieved, ms));
                    if (sample.contains(i)) {
                        contexts.get(strategy).put(i, hits);
                    }
                }
            }
            judgments = scoreGeneration ? scoreSamples(dataset.cases(), contexts) : Map.of();
        } catch (ResourceAccessException | TransientAiException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Model provider unavailable. The comparison was not saved.", ex);
        }

        return transactions.execute(tx ->
                persist(topK, dataset, resolve, observations, baselineComparisonId, baseline, gate, judgments));
    }

    private Set<Integer> generationSample(List<RunQuery> cases) {
        var seen = EnumSet.noneOf(QueryType.class);
        var sample = new HashSet<Integer>();
        for (int i = 0; i < cases.size(); i++) {
            var query = cases.get(i);
            if ("held_out".equals(query.split())) continue;
            QueryType type = query.type();
            if (type == QueryType.OUT_OF_SCOPE || seen.add(type)) {
                sample.add(i);
            }
        }
        return sample;
    }

    private Map<RetrievalStrategy, Map<Integer, GenerationScorer.Trial>> scoreSamples(
            List<RunQuery> cases, Map<RetrievalStrategy, Map<Integer, List<SearchHit>>> contexts) {
        var scored = new EnumMap<RetrievalStrategy, Map<Integer, GenerationScorer.Trial>>(RetrievalStrategy.class);
        for (var entry : contexts.entrySet()) {
            var trials = new HashMap<Integer, GenerationScorer.Trial>();
            for (var item : entry.getValue().entrySet()) {
                var query = cases.get(item.getKey());
                trials.put(item.getKey(), generation.score(query.query(), query.type(), item.getValue()));
            }
            scored.put(entry.getKey(), trials);
        }
        return scored;
    }

    private Map<RetrievalStrategy, EvalRun> loadBaseline(UUID comparisonId, int topK, String datasetName,
                                                        RetrievalRegressionGate gate) {
        if (comparisonId == null) {
            return Map.of();
        }
        var dataset = datasets.findByName(datasetName).orElseThrow(this::incompatibleBaseline);
        var baseline = runs.findAllByComparisonIdAndDatasetIdAndTopK(comparisonId, dataset.getId(), topK)
                .stream().collect(Collectors.toMap(EvalRun::getStrategy, run -> run));
        if (baseline.size() != RetrievalStrategy.values().length || baseline.values().stream().anyMatch(run ->
                run.getRecallAtK() == null || run.getMrr() == null || (gate.latencyToleranceMs() != null
                        && (run.getP50LatencyMs() == null || run.getP95LatencyMs() == null)))) {
            throw incompatibleBaseline();
        }
        return baseline;
    }

    private ResponseStatusException incompatibleBaseline() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "The baseline comparison must contain all three strategies for the same dataset snapshot and topK.");
    }

    private String datasetName(Map<String, UUID> labels) {
        return fixture.name() + ":" + hashes.sha256(fixtureHash + ":" + labels.values());
    }

    private Map<String, UUID> resolveLabels() {
        var documentHashes = new LinkedHashMap<String, String>();
        for (var document : fixture.documents()) {
            documentHashes.put(document.key(), hashes.sha256(document.content()));
        }
        var rows = jdbc.query(LABELS, Map.of("hashes", documentHashes.values()), (rs, row) ->
                new Label(rs.getString("content_hash"), rs.getObject("chunk_id", UUID.class), rs.getInt("chunk_index")));
        var byHash = rows.stream().collect(Collectors.groupingBy(Label::hash));
        var labels = new LinkedHashMap<String, UUID>();
        for (var document : documentHashes.entrySet()) {
            var chunks = byHash.getOrDefault(document.getValue(), List.of());
            if (chunks.size() != 1 || chunks.getFirst().index() != 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Expected one READY chunk for fixture document " + document.getKey()
                                + ". Ingest the exact golden fixture content before evaluating.");
            }
            labels.put(document.getKey(), chunks.getFirst().id());
        }
        return labels;
    }

    private Comparison persist(int topK, RunDataset fixture, java.util.function.Supplier<RunDataset> resolve,
                               Map<RetrievalStrategy, List<RetrievalMetrics.Observation>> observations,
                               UUID baselineComparisonId, Map<RetrievalStrategy, EvalRun> baseline,
                               RetrievalRegressionGate gate,
                               Map<RetrievalStrategy, Map<Integer, GenerationScorer.Trial>> judgments) {
        if (!resolve.get().snapshotName().equals(fixture.snapshotName())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Golden chunks changed during evaluation. Rerun it.");
        }

        String name = fixture.snapshotName();
        UUID datasetId = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO eval_datasets (id, name, description)
                VALUES (:id, :name, :description)
                ON CONFLICT (name) DO NOTHING
                """, Map.of("id", datasetId, "name", name, "description", fixture.description()));
        EvalDataset dataset = datasets.findByName(name).orElseThrow();
        var byText = new HashMap<String, EvalQuery>();
        if (inserted == 1) {
            for (var query : fixture.cases()) {
                UUID[] relevant = query.evidence().stream().flatMap(Collection::stream).distinct().toArray(UUID[]::new);
                var entity = new EvalQuery(dataset, query.query(), query.type(), relevant, query.expectedAnswer());
                entity.setEvaluationSplit(query.split());
                byText.put(query.query(), queries.save(entity));
            }
        } else {
            queries.findAllByDatasetId(dataset.getId()).forEach(query -> byText.put(query.getQueryText(), query));
        }

        UUID comparisonId = UUID.randomUUID();
        var summaries = new ArrayList<StrategyResult>();
        for (var entry : observations.entrySet()) {
            var strategy = entry.getKey();
            var trials = entry.getValue();
            var development = new ArrayList<RetrievalMetrics.Observation>();
            for (int i = 0; i < trials.size(); i++) {
                if (!"held_out".equals(fixture.cases().get(i).split())) development.add(trials.get(i));
            }
            var summary = RetrievalMetrics.summarize(development);
            var run = new EvalRun(dataset, strategy, topK);
            run.setComparisonId(comparisonId);
            run.setRecallAtK(decimal(summary.recall()));
            run.setMrr(decimal(summary.mrr()));
            run.setP50LatencyMs(summary.p50LatencyMs());
            run.setP95LatencyMs(summary.p95LatencyMs());
            List<RetrievalRegressionGate.Regression> regressions = List.of();
            if (baselineComparisonId != null) {
                regressions = gate.compare(baseline.get(strategy), run);
                run.setPassed(regressions.isEmpty());
                run.setNotes("baselineComparisonId=" + baselineComparisonId
                        + ", qualityTolerance=" + gate.qualityTolerance()
                        + ", latencyToleranceMs=" + gate.latencyToleranceMs()
                        + ", regressions=" + regressions);
            }
            var generationTrials = judgments.getOrDefault(strategy, Map.of());
            GenerationSummary generationSummary = generationTrials.isEmpty() ? null
                    : summarizeGeneration(generationTrials.values());
            if (generationSummary != null) {
                run.setLlmJudgeScore(generationSummary.groundedness());
                run.setOutOfScopeRefusalRate(generationSummary.outOfScopeRefusalRate());
                run.setAnswerableFalseRefusalRate(generationSummary.answerableFalseRefusalRate());
            }
            runs.save(run);

            for (int i = 0; i < trials.size(); i++) {
                var trial = trials.get(i);
                var detail = new EvalRunResult(run, byText.get(fixture.cases().get(i).query()));
                detail.setRetrievedChunkIds(trial.retrieved().toArray(UUID[]::new));
                detail.setRankOfFirstHit(trial.firstRank());
                detail.setLatencyMs(trial.latencyMs());
                if (trial.recall() != null) detail.setRecallAtK(BigDecimal.valueOf(trial.recall()));
                var judgment = generationTrials.get(i);
                if (judgment != null) {
                    detail.setLlmAnswer(judgment.answer());
                    detail.setLlmUnanswerable(judgment.refused());
                    detail.setLlmGrounded(judgment.grounded());
                }
                results.save(detail);
            }
            summaries.add(new StrategyResult(run.getId(), strategy, run.getRecallAtK(), run.getMrr(),
                    run.getP50LatencyMs(), run.getP95LatencyMs(), run.getPassed(), regressions, generationSummary));
        }
        int scored = (int) fixture.cases().stream().filter(q -> !q.evidence().isEmpty()).count();
        Boolean passed = baselineComparisonId == null ? null
                : summaries.stream().allMatch(result -> Boolean.TRUE.equals(result.passed()));
        return new Comparison(comparisonId, fixture.name(), dataset.getId(), topK, fixture.cases().size(),
                scored, baselineComparisonId, passed, List.copyOf(summaries));
    }

    static GenerationSummary summarizeGeneration(Collection<GenerationScorer.Trial> trials) {
        var judged = trials.stream().filter(trial -> trial.grounded() != null).toList();
        long answerable = trials.stream().filter(trial -> !trial.expectedRefusal()).count();
        long refusedOutOfScope = trials.stream().filter(GenerationScorer.Trial::expectedRefusal)
                .filter(GenerationScorer.Trial::refused).count();
        long falseRefusals = trials.stream().filter(trial -> !trial.expectedRefusal())
                .filter(GenerationScorer.Trial::refused).count();
        return new GenerationSummary(trials.size(), judged.size(),
                rate(judged.stream().filter(GenerationScorer.Trial::grounded).count(), judged.size()),
                rate(refusedOutOfScope, trials.size() - answerable), rate(falseRefusals, answerable));
    }

    private static BigDecimal rate(long count, long total) {
        return total == 0 ? null : decimal((double) count / total);
    }

    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP);
    }

    private record RunDataset(String name, String snapshotName, String description, List<UUID> documents,
                              List<RunQuery> cases) {}
    private record RunQuery(String query, QueryType type, String split, List<Set<UUID>> evidence,
                            String expectedAnswer) {}

    private record Fixture(String name, String description, List<FixtureDocument> documents, List<FixtureQuery> queries) {}
    private record FixtureDocument(String key, String title, String content) {}
    private record FixtureQuery(String id, QueryType type, String query, List<String> relevantDocuments,
                                String expectedAnswer) {}
    private record Label(String hash, UUID id, int index) {}

    public record Comparison(UUID comparisonId, String dataset, UUID datasetId, int topK, int queryCount,
                             int qualityQueryCount, UUID baselineComparisonId, Boolean passed,
                             List<StrategyResult> strategies) {}

    public record StrategyResult(UUID runId, RetrievalStrategy strategy, BigDecimal recallAtK, BigDecimal mrr,
                                 int p50LatencyMs, int p95LatencyMs, Boolean passed,
                                 List<RetrievalRegressionGate.Regression> regressions, GenerationSummary generation) {}

    public record GenerationSummary(int sampledQueries, int judgedAnswers, BigDecimal groundedness,
                                    BigDecimal outOfScopeRefusalRate, BigDecimal answerableFalseRefusalRate) {}
}
