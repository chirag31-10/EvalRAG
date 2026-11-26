package com.evalrag.retrieval.repository;

import com.evalrag.retrieval.model.SearchHit;
import com.pgvector.PGvector;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ChunkSearchRepository {

    private static final String LEXICAL = """
            SELECT c.id, c.document_id, c.chunk_index, c.heading_path, c.content,
                   ts_rank_cd(c.tsv, q.term) AS score
            FROM document_chunks c
            JOIN documents d ON d.id = c.document_id
            CROSS JOIN websearch_to_tsquery('english', :query) AS q(term)
            WHERE d.status = 'READY' AND c.tsv @@ q.term %s
            ORDER BY score DESC, c.id
            LIMIT :limit
            """;

    private static final String VECTOR = """
            SELECT id, document_id, chunk_index, heading_path, content, 1 - distance AS score
            FROM (
                SELECT c.id, c.document_id, c.chunk_index, c.heading_path, c.content,
                       c.embedding <=> CAST(:embedding AS vector) AS distance
                FROM document_chunks c
                JOIN documents d ON d.id = c.document_id
                WHERE d.status = 'READY' AND c.embedding IS NOT NULL %s
                ORDER BY distance
                LIMIT :limit
            ) nearest
            ORDER BY distance, id
            """;

    private static final RowMapper<SearchHit> HIT = (rs, row) -> new SearchHit(
            rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
            rs.getInt("chunk_index"), rs.getString("heading_path"),
            rs.getString("content"), rs.getDouble("score"));

    private final NamedParameterJdbcTemplate jdbc;

    public ChunkSearchRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SearchHit> lexical(String query, int limit) {
        return jdbc.query(LEXICAL.formatted(""), Map.of("query", query, "limit", limit), HIT);
    }

    public List<SearchHit> lexical(String query, int limit, List<UUID> documentIds) {
        return jdbc.query(LEXICAL.formatted("AND c.document_id IN (:documents)"),
                Map.of("query", query, "limit", limit, "documents", documentIds), HIT);
    }

    public List<SearchHit> vector(float[] embedding, int limit, List<UUID> documentIds) {
        return jdbc.query(VECTOR.formatted("AND c.document_id IN (:documents)"),
                Map.of("embedding", new PGvector(embedding).getValue(), "limit", limit, "documents", documentIds), HIT);
    }

    public List<SearchHit> vector(float[] embedding, int limit) {
        return jdbc.query(VECTOR.formatted(""), Map.of("embedding", new PGvector(embedding).getValue(), "limit", limit), HIT);
    }
}
