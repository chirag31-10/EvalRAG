package com.evalrag.eval.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Profile("eval")
@RestController
@Transactional(readOnly = true)
public class EvaluationReportsController {

    private final JdbcTemplate jdbc;

    public EvaluationReportsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/evaluations/comparisons")
    public List<Map<String, Object>> comparisons() {
        return jdbc.queryForList("""
                SELECT r.comparison_id, split_part(d.name, ':', 1) AS dataset,
                       r.top_k, max(r.run_at) AS run_at, bool_and(r.passed) AS passed,
                       max(substring(r.notes FROM 'baselineComparisonId=([0-9a-f-]{36})')) AS baseline_id
                FROM eval_runs r JOIN eval_datasets d ON d.id = r.dataset_id
                WHERE r.comparison_id IS NOT NULL
                GROUP BY r.comparison_id, d.name, r.top_k
                ORDER BY run_at DESC, r.comparison_id
                LIMIT 25
                """);
    }

    @GetMapping("/api/v1/evaluations/comparisons/{id}")
    public Report comparison(@PathVariable UUID id) {
        var strategies = jdbc.queryForList("""
                SELECT strategy, recall_at_k, mrr, p50_latency_ms, p95_latency_ms, passed, notes,
                       llm_judge_score, out_of_scope_refusal_rate, answerable_false_refusal_rate
                FROM eval_runs WHERE comparison_id = ?
                ORDER BY CASE strategy WHEN 'LEXICAL_ONLY' THEN 0 WHEN 'VECTOR_ONLY' THEN 1 ELSE 2 END
                """, id);
        if (strategies.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Saved comparison not found.");
        }

        var trials = jdbc.query("""
                SELECT q.id, q.query_type, q.query_text, q.evaluation_split, r.strategy,
                       t.rank_of_first_hit, t.latency_ms, t.recall_at_k,
                       t.llm_answer, t.llm_unanswerable, t.llm_grounded,
                       ARRAY(
                           SELECT coalesce(c.heading_path, e.chunk_id::text)
                           FROM unnest(q.expected_chunk_ids) WITH ORDINALITY AS e(chunk_id, position)
                           LEFT JOIN document_chunks c ON c.id = e.chunk_id
                           ORDER BY e.position
                       ) AS expected_sources,
                       ARRAY(
                           SELECT array_position(t.retrieved_chunk_ids, e.chunk_id)
                           FROM unnest(q.expected_chunk_ids) WITH ORDINALITY AS e(chunk_id, position)
                           ORDER BY e.position
                       ) AS expected_ranks
                FROM eval_runs r JOIN eval_run_results t ON r.id = t.run_id
                JOIN eval_queries q ON q.id = t.query_id
                WHERE r.comparison_id = ?
                ORDER BY q.query_type, q.query_text, r.strategy
                """, (rs, row) -> new Trial(rs.getObject("id", UUID.class), rs.getString("query_type"),
                rs.getString("query_text"), rs.getString("strategy"), rs.getString("evaluation_split"),
                rs.getBigDecimal("recall_at_k"), (Integer) rs.getObject("rank_of_first_hit"),
                (Integer) rs.getObject("latency_ms"), rs.getString("llm_answer"),
                (Boolean) rs.getObject("llm_unanswerable"), (Boolean) rs.getObject("llm_grounded"),
                (String[]) rs.getArray("expected_sources").getArray(),
                (Integer[]) rs.getArray("expected_ranks").getArray()), id);
        var categories = jdbc.queryForList("""
                SELECT q.evaluation_split, coalesce(q.query_type, 'ALL') AS category, r.strategy,
                       count(*) AS query_count, count(t.recall_at_k) AS quality_query_count,
                       round(avg(t.recall_at_k), 4) AS recall_at_k,
                       round(avg(CASE WHEN t.recall_at_k IS NOT NULL
                           THEN coalesce(1.0 / nullif(t.rank_of_first_hit, 0), 0) END), 4) AS mrr,
                       percentile_disc(0.50) WITHIN GROUP (ORDER BY t.latency_ms) AS p50_latency_ms,
                       percentile_disc(0.95) WITHIN GROUP (ORDER BY t.latency_ms) AS p95_latency_ms,
                       round(avg(CASE WHEN q.query_type = 'MULTI_CONSTRAINT' AND t.recall_at_k IS NOT NULL
                           THEN (t.recall_at_k = 1)::int END), 4) AS complete_evidence_rate
                FROM eval_runs r JOIN eval_run_results t ON t.run_id = r.id
                JOIN eval_queries q ON q.id = t.query_id
                WHERE r.comparison_id = ? AND q.evaluation_split IS NOT NULL
                GROUP BY GROUPING SETS ((q.evaluation_split, r.strategy, q.query_type),
                                        (q.evaluation_split, r.strategy))
                ORDER BY q.evaluation_split, category, r.strategy
                """, id);
        return new Report(id, strategies, trials, categories);
    }

    public record Report(UUID comparisonId, List<Map<String, Object>> strategies, List<Trial> queries,
                         List<Map<String, Object>> categories) {}

    public record Trial(UUID queryId, String queryType, String query, String strategy, String split,
                        java.math.BigDecimal recallAtK, Integer firstRank,
                        Integer latencyMs, String answer, Boolean unanswerable, Boolean grounded,
                        String[] expectedSources, Integer[] expectedRanks) {}
}
