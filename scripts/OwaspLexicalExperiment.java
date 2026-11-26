package com.evalrag.eval.service;

import com.evalrag.eval.model.QueryType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class OwaspLexicalExperiment {

    private static final int TOP_K = 5;
    private static final UUID SAVED_BASELINE = UUID.fromString("77b13e24-9073-4756-88cf-565a2b7913bb");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_]+(?:-[A-Za-z0-9_]+)*-?");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Z]{2,}|.*[a-z][A-Z].*|.*[0-9].*|.*[-_].*");
    private static final Set<String> BROAD = Set.of("api", "http", "https", "jwt", "oauth", "oauth2",
            "sql", "rest", "tls", "mime", "id", "url", "json", "client-side", "full-text");

    private static final String SEARCH = """
            WITH query_features AS (
                SELECT websearch_to_tsquery('english', :question) AS strict_query,
                       tsvector_to_array(to_tsvector('english', :question)) AS terms,
                       ARRAY[:identifiers]::text[] AS identifiers
            ),
            scoped AS (
                SELECT c.id, c.tsv, c.content, coalesce(c.heading_path, '') AS heading, f.*,
                       c.tsv @@ f.strict_query AS strict_match
                FROM document_chunks c JOIN documents d ON d.id = c.document_id
                CROSS JOIN query_features f
                WHERE d.status = 'READY' AND c.document_id IN (:documents)
            ),
            ranked AS (
                SELECT s.id, s.strict_match,
                       (SELECT count(*) FROM unnest(s.identifiers) AS term
                        WHERE s.content ~* term OR (:boostHeading AND s.heading ~* term)) AS identifier_matches,
                       ts_rank_cd(s.tsv, s.strict_query) AS strict_score,
                       cardinality(ARRAY(SELECT unnest(s.terms)
                           INTERSECT SELECT unnest(tsvector_to_array(s.tsv))))::double precision
                               / greatest(1, cardinality(s.terms)) AS body_coverage,
                       CASE WHEN :boostHeading THEN cardinality(ARRAY(SELECT unnest(s.terms)
                           INTERSECT SELECT unnest(tsvector_to_array(to_tsvector('english', s.heading)))))::double precision
                               / greatest(1, cardinality(s.terms)) ELSE 0 END AS heading_coverage
                FROM scoped s
            )
            SELECT id FROM ranked
            WHERE strict_match OR identifier_matches > 0
            ORDER BY identifier_matches DESC,
                     CASE WHEN identifier_matches > 0 THEN body_coverage ELSE strict_score END
                         + 0.25 * heading_coverage DESC,
                     id
            LIMIT :limit
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final OwaspEvaluationFixture fixture;

    OwaspLexicalExperiment(NamedParameterJdbcTemplate jdbc, OwaspEvaluationFixture fixture) {
        this.jdbc = jdbc;
        this.fixture = fixture;
    }

    void run() {
        var snapshot = fixture.load(Path.of("src/test/resources/eval/golden_dataset.json"));
        var cases = snapshot.cases().stream().filter(row -> row.split().equals("development")).toList();
        var saved = jdbc.query("""
                SELECT q.query_text, t.retrieved_chunk_ids, t.latency_ms
                FROM eval_run_results t JOIN eval_runs r ON r.id=t.run_id JOIN eval_queries q ON q.id=t.query_id
                WHERE r.comparison_id=:id AND r.top_k=5 AND r.strategy='LEXICAL_ONLY'
                  AND q.evaluation_split='development'
                """, Map.of("id", SAVED_BASELINE), (rs,i) -> new Saved(rs.getString("query_text"),
                Arrays.asList((UUID[]) rs.getArray("retrieved_chunk_ids").getArray()), rs.getInt("latency_ms")))
                .stream().collect(Collectors.toMap(Saved::query, row -> row));
        if (saved.size() != 54 || cases.size() != 54) {
            throw new IllegalStateException("Unexpected development comparison");
        }
        var byVariant = new EnumMap<Variant, List<Trial>>(Variant.class);
        for (var variant : Variant.values()) byVariant.put(variant, new ArrayList<>());
        var experiments = List.of(Variant.HEADING_BOOST, Variant.IDENTIFIER_FIRST, Variant.COMBINED);
        int detected = 0;
        for (int i = 0; i < cases.size(); i++) {
            var query = cases.get(i);
            var row = Objects.requireNonNull(saved.get(query.question()));
            var baseline = RetrievalMetrics.scoreGroups(query.evidence(), row.ids(), row.latency());
            byVariant.get(Variant.SAVED_BASELINE).add(new Trial(query.type(), baseline));
            var terms = identifiers(query.question());
            if (!terms.isEmpty()) detected++;
            for (int offset = 0; offset < experiments.size(); offset++) {
                var variant = experiments.get((i + offset) % experiments.size());
                List<String> patterns = variant.identifiers ? terms : List.of();
                long start = System.nanoTime();
                var ids = search(query.question(), patterns, variant.headings, snapshot.documents(), TOP_K);
                int ms = (int)((System.nanoTime() - start) / 1_000_000L);
                var observation = RetrievalMetrics.scoreGroups(query.evidence(), ids, ms);
                byVariant.get(variant).add(new Trial(query.type(), observation));
                if (variant == Variant.COMBINED && observation.recall() != null
                        && !Objects.equals(baseline.firstRank(), observation.firstRank())) {
                    System.out.printf("OWASP_LEXICAL_CHANGE old=%s new=%s recall=%s query=%s%n",
                            baseline.firstRank(), observation.firstRank(), observation.recall(), query.question());
                }
            }
        }
        for (var item : byVariant.entrySet()) {
            summarize(item.getKey(), "ALL", item.getValue());
            for (var type : List.of(QueryType.EXACT_MATCH, QueryType.CONCEPTUAL, QueryType.MULTI_CONSTRAINT)) {
                summarize(item.getKey(), type.name(), item.getValue().stream().filter(row -> row.type() == type).toList());
            }
        }
        System.out.printf("OWASP_LEXICAL_VERIFIED topK=%d development=%d held_out_scored=0 detected_identifiers=%d%n",
                TOP_K, cases.size(), detected);
    }

    List<UUID> combined(String question, List<UUID> documents, int limit) {
        return search(question, identifiers(question), true, documents, limit);
    }

    private List<UUID> search(String question, List<String> patterns, boolean headings, List<UUID> documents, int limit) {
        return jdbc.query(SEARCH, Map.of("question", question, "identifiers", patterns,
                        "boostHeading", headings, "documents", documents, "limit", limit),
                (rs, rowNumber) -> rs.getObject("id", UUID.class));
    }

    private List<String> identifiers(String question) {
        var tokens = TOKEN.matcher(question);
        var terms = new LinkedHashSet<String>();
        while (tokens.find()) {
            var term = tokens.group();
            String lower = term.toLowerCase(Locale.ROOT);
            if (term.length() >= 3 && term.chars().anyMatch(Character::isLetter)
                    && !BROAD.contains(lower) && IDENTIFIER.matcher(term).matches()) {
                terms.add("(^|[^[:alnum:]_-])" + lower + "($|[^[:alnum:]_-])");
            }
        }
        return terms.stream().limit(4).toList();
    }

    private void summarize(Variant variant, String category, List<Trial> trials) {
        var summary = RetrievalMetrics.summarize(trials.stream().map(Trial::value).toList());
        long complete = trials.stream().filter(row -> row.type() == QueryType.MULTI_CONSTRAINT)
                .filter(row -> Double.valueOf(1).equals(row.value().recall())).count();
        long multi = trials.stream().filter(row -> row.type() == QueryType.MULTI_CONSTRAINT).count();
        long empty = trials.stream().filter(row -> row.value().retrieved().isEmpty()).count();
        System.out.printf(Locale.ROOT,
                "OWASP_LEXICAL_RESULT %s %s recall=%.4f mrr=%.4f p50=%d p95=%d empty=%d/%d complete=%d/%d%n",
                variant, category, summary.recall(), summary.mrr(), summary.p50LatencyMs(), summary.p95LatencyMs(),
                empty, trials.size(), complete, multi);
    }

    private enum Variant {
        SAVED_BASELINE(false, false),
        HEADING_BOOST(false, true),
        IDENTIFIER_FIRST(true, false),
        COMBINED(true, true);

        final boolean identifiers;
        final boolean headings;

        Variant(boolean identifiers, boolean headings) {
            this.identifiers = identifiers;
            this.headings = headings;
        }
    }

    private record Saved(String query, List<UUID> ids, int latency) {}
    private record Trial(QueryType type, RetrievalMetrics.Observation value) {}
}
