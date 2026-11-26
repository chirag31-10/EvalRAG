package com.evalrag.eval.service;

import com.evalrag.document.service.EmbeddingService;
import com.evalrag.eval.model.QueryType;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.repository.ChunkSearchRepository;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

final class OwaspRrfExperiment {

    private static final int TOP_K = 5;
    private static final int CANDIDATES = 20;
    private static final int RRF_CONSTANT = 60;
    private static final UUID BASELINE = UUID.fromString("77b13e24-9073-4756-88cf-565a2b7913bb");
    // Selected on development before the held-out replay.
    private static final double FROZEN_LEXICAL_WEIGHT = 0.25;
    private static final List<Double> DEVELOPMENT_WEIGHTS = List.of(1.0, 0.75, 0.5, FROZEN_LEXICAL_WEIGHT);

    private final NamedParameterJdbcTemplate jdbc;
    private final OwaspEvaluationFixture fixture;
    private final EmbeddingService embeddings;
    private final ChunkSearchRepository repository;

    OwaspRrfExperiment(NamedParameterJdbcTemplate jdbc, OwaspEvaluationFixture fixture,
                       EmbeddingService embeddings, ChunkSearchRepository repository) {
        this.jdbc = jdbc;
        this.fixture = fixture;
        this.embeddings = embeddings;
        this.repository = repository;
    }

    void run() {
        run("development", 54, DEVELOPMENT_WEIGHTS, Mode.BENCHMARK);
    }

    void validateHeldOut() {
        run("held_out", 18, List.of(FROZEN_LEXICAL_WEIGHT), Mode.BENCHMARK);
    }

    void traceHeldOut() {
        run("held_out", 18, List.of(FROZEN_LEXICAL_WEIGHT), Mode.TRACE);
    }

    void validateDevelopmentGuard() {
        run("development", 54, List.of(FROZEN_LEXICAL_WEIGHT), Mode.VECTOR_GUARD);
    }

    private void run(String split, int expectedCases, List<Double> weights, Mode mode) {
        var snapshot = fixture.load(Path.of("src/test/resources/eval/golden_dataset.json"));
        var cases = snapshot.cases().stream().filter(row -> row.split().equals(split)).toList();
        var saved = savedRankings(split);
        if (cases.size() != expectedCases || saved.size() != 2 * expectedCases) {
            throw new IllegalStateException("Unexpected comparison size for " + split);
        }

        var vectors = embeddings.embedAll(cases.stream().map(OwaspEvaluationFixture.Case::question).toList());
        var lexical = new OwaspLexicalExperiment(jdbc, fixture);
        var results = new LinkedHashMap<String, List<Trial>>();
        int vectorDrift = 0;
        int currentHybridDrift = 0;
        int guardReordered = 0;
        for (int i = 0; i < cases.size(); i++) {
            var row = cases.get(i);
            var savedVector = Objects.requireNonNull(saved.get(new Key(row.question(), "VECTOR_ONLY")));
            var savedHybrid = Objects.requireNonNull(saved.get(new Key(row.question(), "HYBRID_RRF")));
            record(results, "SAVED_VECTOR", row, savedVector);
            record(results, "SAVED_HYBRID", row, savedHybrid);

            var vectorRanks = repository.vector(vectors.get(i), CANDIDATES, snapshot.documents()).stream()
                    .map(SearchHit::chunkId).toList();
            var lexicalRanks = lexical.combined(row.question(), snapshot.documents(), CANDIDATES);
            var vectorTop = vectorRanks.stream().limit(TOP_K).toList();
            if (!vectorTop.equals(savedVector)) vectorDrift++;
            record(results, "VECTOR", row, vectorTop);
            if (mode == Mode.BENCHMARK && "development".equals(split)) {
                record(results, "COMBINED_LEXICAL", row, lexicalRanks.stream().limit(TOP_K).toList());
            }
            if (mode == Mode.VECTOR_GUARD) {
                var currentLexical = repository.lexical(row.question(), CANDIDATES, snapshot.documents()).stream()
                        .map(SearchHit::chunkId).toList();
                var current = fuse(vectorRanks, currentLexical, 1.0).stream().limit(TOP_K).toList();
                if (!current.equals(savedHybrid)) currentHybridDrift++;
                record(results, "CURRENT_HYBRID", row, current);

                // Filter on vector membership after assigning lexical ranks.
                var guarded = fuse(vectorTop, lexicalRanks, FROZEN_LEXICAL_WEIGHT, vectorTop::contains);
                if (!guarded.equals(vectorTop)) guardReordered++;
                record(results, "VECTOR_GUARD", row, guarded);
            }
            for (double weight : weights) {
                var fused = fuse(vectorRanks, lexicalRanks, weight);
                var top = fused.stream().limit(TOP_K).toList();
                record(results, "RRF_" + weight, row, top);
                if (mode == Mode.TRACE && (regressed(row, savedHybrid, top) || regressed(row, vectorTop, top)
                        || regressed(row, savedVector, top))) {
                    trace(row, savedHybrid, savedVector, vectorRanks, lexicalRanks, fused, weight);
                }
            }
        }

        results.forEach((name, rows) -> {
            summarize(split, name, "ALL", rows);
            for (var type : List.of(QueryType.EXACT_MATCH, QueryType.CONCEPTUAL, QueryType.MULTI_CONSTRAINT)) {
                summarize(split, name, type.name(), rows.stream().filter(row -> row.type() == type).toList());
            }
        });
        System.out.printf("OWASP_RRF_VERIFIED split=%s topK=%d candidateDepth=%d queries=%d vectorDrift=%d%n",
                split, TOP_K, CANDIDATES, cases.size(), vectorDrift);
        if (mode == Mode.VECTOR_GUARD) {
            System.out.printf("OWASP_RRF_GUARD cutoff=%d lexicalWeight=%.2f currentHybridDrift=%d reordered=%d%n",
                    TOP_K, FROZEN_LEXICAL_WEIGHT, currentHybridDrift, guardReordered);
        }
    }

    private Map<Key, List<UUID>> savedRankings(String split) {
        var rankings = new HashMap<Key, List<UUID>>();
        jdbc.query("""
                SELECT q.query_text, r.strategy, t.retrieved_chunk_ids
                FROM eval_run_results t JOIN eval_runs r ON r.id=t.run_id JOIN eval_queries q ON q.id=t.query_id
                WHERE r.comparison_id=:id AND r.top_k=:topK
                  AND r.strategy IN ('VECTOR_ONLY', 'HYBRID_RRF') AND q.evaluation_split=:split
                """, Map.of("id", BASELINE, "topK", TOP_K, "split", split), rs -> {
            var key = new Key(rs.getString("query_text"), rs.getString("strategy"));
            var ids = List.of((UUID[]) rs.getArray("retrieved_chunk_ids").getArray());
            if (rankings.putIfAbsent(key, ids) != null) {
                throw new IllegalStateException("Duplicate saved ranking for " + key);
            }
        });
        return rankings;
    }

    private static List<UUID> fuse(List<UUID> vector, List<UUID> lexical, double lexicalWeight) {
        return fuse(vector, lexical, lexicalWeight, id -> true);
    }

    private static List<UUID> fuse(List<UUID> vector, List<UUID> lexical, double lexicalWeight,
                                   Predicate<UUID> eligibleForLexicalBoost) {
        var scores = new HashMap<UUID, Double>();
        addRanks(scores, vector, 1.0, id -> true);
        addRanks(scores, lexical, lexicalWeight, eligibleForLexicalBoost);
        return scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey).toList();
    }

    private static void addRanks(Map<UUID, Double> scores, List<UUID> ranked, double weight, Predicate<UUID> eligible) {
        for (int i = 0; i < ranked.size(); i++) {
            UUID id = ranked.get(i);
            if (eligible.test(id)) {
                scores.merge(id, weight / (RRF_CONSTANT + i + 1), Double::sum);
            }
        }
    }

    private static boolean regressed(OwaspEvaluationFixture.Case row, List<UUID> reference, List<UUID> candidate) {
        var before = RetrievalMetrics.scoreGroups(row.evidence(), reference, 0);
        var after = RetrievalMetrics.scoreGroups(row.evidence(), candidate, 0);
        return before.recall() != null && (after.recall() < before.recall()
                || rankOrMissing(after.firstRank()) > rankOrMissing(before.firstRank()));
    }

    private static int rankOrMissing(Integer rank) {
        return rank == null ? Integer.MAX_VALUE : rank;
    }

    private void trace(OwaspEvaluationFixture.Case row, List<UUID> savedHybrid, List<UUID> savedVector,
                       List<UUID> vector, List<UUID> lexical, List<UUID> fused, double weight) {
        System.out.printf("OWASP_RRF_TRACE query=%s category=%s%n", row.question(), row.type());
        var inspected = new LinkedHashSet<>(fused.stream().limit(TOP_K).toList());
        row.evidence().stream().filter(group -> group.stream().anyMatch(id ->
                        savedHybrid.contains(id) || savedVector.contains(id)
                                || rank(vector, id) > 0 && rank(vector, id) <= TOP_K
                                || rank(fused, id) > 0 && rank(fused, id) <= TOP_K))
                .forEach(inspected::addAll);
        var metadata = new HashMap<UUID, String>();
        jdbc.query("""
                SELECT c.id, d.title, c.heading_path, c.chunk_index
                FROM document_chunks c JOIN documents d ON d.id=c.document_id
                WHERE c.id IN (:ids)
                """, Map.of("ids", inspected), rs -> {
            metadata.put(rs.getObject("id", UUID.class), rs.getString("title") + " > "
                    + rs.getString("heading_path") + " (#" + rs.getInt("chunk_index") + ")");
        });
        for (var id : inspected) {
            int vectorRank = rank(vector, id);
            int lexicalRank = rank(lexical, id);
            var groups = new ArrayList<Integer>();
            for (int i = 0; i < row.evidence().size(); i++) {
                if (row.evidence().get(i).contains(id)) groups.add(i + 1);
            }
            double vectorScore = vectorRank == 0 ? 0 : 1.0 / (RRF_CONSTANT + vectorRank);
            double lexicalScore = lexicalRank == 0 ? 0 : weight / (RRF_CONSTANT + lexicalRank);
            System.out.printf(Locale.ROOT,
                    "OWASP_RRF_CHUNK id=%s evidence=%s savedHybrid=%d savedVector=%d vector=%d lexical=%d fused=%d vectorScore=%.7f lexicalScore=%.7f passage=%s%n",
                    id, groups, rank(savedHybrid, id), rank(savedVector, id), vectorRank, lexicalRank,
                    rank(fused, id), vectorScore, lexicalScore, metadata.get(id));
        }
    }

    // A zero rank signals absence from that ranking's candidate list.
    private static int rank(List<UUID> ids, UUID id) {
        return ids.indexOf(id) + 1;
    }

    private static void record(Map<String, List<Trial>> groups, String label,
                               OwaspEvaluationFixture.Case row, List<UUID> ranking) {
        // Ranking-only replay shares one embedding across arms. Zero here is unused and is not reported.
        var score = RetrievalMetrics.scoreGroups(row.evidence(), ranking, 0);
        groups.computeIfAbsent(label, ignored -> new ArrayList<>()).add(new Trial(row.type(), score));
    }

    private static void summarize(String split, String label, String category, List<Trial> rows) {
        var summary = RetrievalMetrics.summarize(rows.stream().map(Trial::score).toList());
        long count = rows.stream().filter(row -> row.score().recall() != null).count();
        System.out.printf(Locale.ROOT, "OWASP_RRF_RESULT split=%s %s %s n=%d recall=%.4f mrr=%.4f%n",
                split, label, category, count, summary.recall(), summary.mrr());
    }

    private enum Mode { BENCHMARK, TRACE, VECTOR_GUARD }

    private record Key(String question, String strategy) {}
    private record Trial(QueryType type, RetrievalMetrics.Observation score) {}
}
