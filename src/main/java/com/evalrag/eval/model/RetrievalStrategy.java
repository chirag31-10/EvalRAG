package com.evalrag.eval.model;

/**
 * The three retrieval strategies benchmarked by the evaluation harness.
 *
 * <ul>
 *   <li>{@code VECTOR_ONLY} — pgvector cosine ANN search only.</li>
 *   <li>{@code LEXICAL_ONLY} — PostgreSQL full-text search (ts_rank_cd) only.</li>
 *   <li>{@code HYBRID_RRF} — Both strategies run in parallel, results merged
 *       with Reciprocal Rank Fusion (RRF). This is the production default.</li>
 * </ul>
 */
public enum RetrievalStrategy {
    VECTOR_ONLY,
    LEXICAL_ONLY,
    HYBRID_RRF
}
