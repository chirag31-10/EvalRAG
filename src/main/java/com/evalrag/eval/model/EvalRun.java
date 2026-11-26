package com.evalrag.eval.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Aggregate metrics for one retrieval strategy run against a golden dataset.
 *
 * <p>One {@code EvalRun} row is created per strategy per invocation of the
 * evaluation harness. Storing runs historically enables regression detection:
 * query the last N runs for a given dataset+strategy and compare metrics.
 */
@Entity
@Table(name = "eval_runs")
public class EvalRun {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dataset_id", nullable = false)
    private EvalDataset dataset;

    @Enumerated(EnumType.STRING)
    @Column(name = "strategy", nullable = false)
    private RetrievalStrategy strategy;

    @Column(name = "comparison_id", updatable = false)
    private UUID comparisonId;

    @Column(name = "top_k", nullable = false)
    private int topK;

    @Column(name = "recall_at_k", precision = 5, scale = 4)
    private BigDecimal recallAtK;

    @Column(name = "mrr", precision = 5, scale = 4)
    private BigDecimal mrr;

    @Column(name = "p50_latency_ms")
    private Integer p50LatencyMs;

    @Column(name = "p95_latency_ms")
    private Integer p95LatencyMs;

    @Column(name = "llm_judge_score", precision = 5, scale = 4)
    private BigDecimal llmJudgeScore;


    @Column(name = "out_of_scope_refusal_rate", precision = 5, scale = 4)
    private BigDecimal outOfScopeRefusalRate;

    @Column(name = "answerable_false_refusal_rate", precision = 5, scale = 4)
    private BigDecimal answerableFalseRefusalRate;

    /** Regression gate: false if any metric falls below the configured baseline. */
    @Column(name = "passed")
    private Boolean passed;

    @Column(name = "run_at", nullable = false, updatable = false)
    private OffsetDateTime runAt;

    @Column(name = "notes")
    private String notes;

    @PrePersist
    void prePersist() { this.runAt = OffsetDateTime.now(); }

    protected EvalRun() {}

    public EvalRun(EvalDataset dataset, RetrievalStrategy strategy, int topK) {
        this.dataset = dataset;
        this.strategy = strategy;
        this.topK = topK;
    }

    public UUID getId() { return id; }
    public EvalDataset getDataset() { return dataset; }
    public RetrievalStrategy getStrategy() { return strategy; }
    public void setComparisonId(UUID comparisonId) { this.comparisonId = comparisonId; }
    public int getTopK() { return topK; }

    public BigDecimal getRecallAtK() { return recallAtK; }
    public void setRecallAtK(BigDecimal recallAtK) { this.recallAtK = recallAtK; }

    public BigDecimal getMrr() { return mrr; }
    public void setMrr(BigDecimal mrr) { this.mrr = mrr; }

    public Integer getP50LatencyMs() { return p50LatencyMs; }
    public void setP50LatencyMs(Integer p50LatencyMs) { this.p50LatencyMs = p50LatencyMs; }

    public Integer getP95LatencyMs() { return p95LatencyMs; }
    public void setP95LatencyMs(Integer p95LatencyMs) { this.p95LatencyMs = p95LatencyMs; }

    public BigDecimal getLlmJudgeScore() { return llmJudgeScore; }
    public void setLlmJudgeScore(BigDecimal llmJudgeScore) { this.llmJudgeScore = llmJudgeScore; }

    public void setOutOfScopeRefusalRate(BigDecimal rate) { this.outOfScopeRefusalRate = rate; }
    public void setAnswerableFalseRefusalRate(BigDecimal rate) { this.answerableFalseRefusalRate = rate; }

    public Boolean getPassed() { return passed; }
    public void setPassed(Boolean passed) { this.passed = passed; }

    public OffsetDateTime getRunAt() { return runAt; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
