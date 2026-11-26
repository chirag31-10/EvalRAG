package com.evalrag.eval.model;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A single golden query within an {@link EvalDataset}.
 *
 * <p>{@code expectedChunkIds} is a PostgreSQL {@code UUID[]} array storing the
 * ground-truth chunk IDs whose presence in the top-K results constitutes a
 * "hit" for Recall@K and MRR metrics. Using an array column avoids a join
 * table for a simple read-only association.
 */
@Entity
@Table(name = "eval_queries")
public class EvalQuery {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dataset_id", nullable = false)
    private EvalDataset dataset;

    @Column(name = "query_text", nullable = false)
    private String queryText;

    @Enumerated(EnumType.STRING)
    @Column(name = "query_type", nullable = false)
    private QueryType queryType;

    /** Ground-truth chunk UUIDs for Recall@K / MRR computation. */
    @Column(name = "expected_chunk_ids", columnDefinition = "UUID[]")
    @JdbcTypeCode(SqlTypes.ARRAY)
    private UUID[] expectedChunkIds;

    /** Reference answer for LLM-as-Judge exact-match checking. Nullable. */
    @Column(name = "evaluation_split")
    private String evaluationSplit;

    @Column(name = "expected_answer")
    private String expectedAnswer;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    void prePersist() { this.createdAt = OffsetDateTime.now(); }

    protected EvalQuery() {}

    public EvalQuery(EvalDataset dataset, String queryText, QueryType queryType,
                     UUID[] expectedChunkIds, String expectedAnswer) {
        this.dataset = dataset;
        this.queryText = queryText;
        this.queryType = queryType;
        this.expectedChunkIds = expectedChunkIds;
        this.expectedAnswer = expectedAnswer;
    }

    public void setEvaluationSplit(String split) { this.evaluationSplit = split; }

    public UUID getId() { return id; }
    public EvalDataset getDataset() { return dataset; }
    public String getQueryText() { return queryText; }
    public QueryType getQueryType() { return queryType; }
    public UUID[] getExpectedChunkIds() { return expectedChunkIds; }
    public void setExpectedChunkIds(UUID[] expectedChunkIds) { this.expectedChunkIds = expectedChunkIds; }
    public String getExpectedAnswer() { return expectedAnswer; }
    public void setExpectedAnswer(String expectedAnswer) { this.expectedAnswer = expectedAnswer; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
}
