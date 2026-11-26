package com.evalrag.eval.model;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Per-query detail row for one {@link EvalRun}.
 *
 * <p>Stores retrieved chunk IDs and the rank of the first relevant hit,
 * enabling offline recomputation of Recall@K and MRR at any K without
 * re-running retrieval. Also captures the LLM-generated answer and the
 * LLM-as-Judge groundedness verdict for sampled queries.
 */
@Entity
@Table(name = "eval_run_results")
public class EvalRunResult {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    private EvalRun run;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "query_id", nullable = false)
    private EvalQuery query;

    /** The ordered list of chunk UUIDs returned by the retrieval strategy. */
    @Column(name = "retrieved_chunk_ids", columnDefinition = "UUID[]")
    @JdbcTypeCode(SqlTypes.ARRAY)
    private UUID[] retrievedChunkIds;

    /**
     * 1-based rank of the first ground-truth chunk in the result list.
     * Null means no relevant chunk appeared in the top-K results (miss).
     */
    @Column(name = "rank_of_first_hit")
    private Integer rankOfFirstHit;

    @Column(name = "recall_at_k")
    private java.math.BigDecimal recallAtK;

    @Column(name = "latency_ms")
    private Integer latencyMs;

    @Column(name = "llm_answer")
    private String llmAnswer;

    /** LLM-as-Judge verdict: was the answer grounded in retrieved context? */
    @Column(name = "llm_grounded")
    private Boolean llmGrounded;

    @Column(name = "llm_unanswerable")
    private Boolean llmUnanswerable;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    void prePersist() { this.createdAt = OffsetDateTime.now(); }

    protected EvalRunResult() {}

    public EvalRunResult(EvalRun run, EvalQuery query) {
        this.run = run;
        this.query = query;
    }

    public void setRecallAtK(java.math.BigDecimal recallAtK) { this.recallAtK = recallAtK; }

    public UUID getId() { return id; }
    public EvalRun getRun() { return run; }
    public EvalQuery getQuery() { return query; }

    public UUID[] getRetrievedChunkIds() { return retrievedChunkIds; }
    public void setRetrievedChunkIds(UUID[] retrievedChunkIds) { this.retrievedChunkIds = retrievedChunkIds; }

    public Integer getRankOfFirstHit() { return rankOfFirstHit; }
    public void setRankOfFirstHit(Integer rankOfFirstHit) { this.rankOfFirstHit = rankOfFirstHit; }

    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }

    public String getLlmAnswer() { return llmAnswer; }
    public void setLlmAnswer(String llmAnswer) { this.llmAnswer = llmAnswer; }

    public Boolean getLlmGrounded() { return llmGrounded; }
    public void setLlmGrounded(Boolean llmGrounded) { this.llmGrounded = llmGrounded; }

    public void setLlmUnanswerable(Boolean llmUnanswerable) { this.llmUnanswerable = llmUnanswerable; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
}
