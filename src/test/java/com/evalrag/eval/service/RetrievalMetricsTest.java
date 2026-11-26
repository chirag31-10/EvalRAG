package com.evalrag.eval.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RetrievalMetricsTest {

    @Test
    void scoresPartialRecallAndCountsRepeatedIdsOnlyOnce() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID irrelevant = UUID.randomUUID();

        var score = RetrievalMetrics.score(Set.of(first, second), List.of(irrelevant, first, first), 100);

        assertThat(score.recall()).isEqualTo(0.5);
        assertThat(score.firstRank()).isEqualTo(2);
    }

    @Test
    void countsOverlappingChunksAsOneEvidenceItem() {
        UUID first = UUID.randomUUID();
        UUID overlapping = UUID.randomUUID();
        UUID secondEvidence = UUID.randomUUID();
        var groups = List.of(Set.of(first, overlapping), Set.of(secondEvidence));

        var score = RetrievalMetrics.scoreGroups(groups, List.of(UUID.randomUUID(), overlapping, first), 10);

        assertThat(score.firstRank()).isEqualTo(2);
        assertThat(score.recall()).isEqualTo(0.5);
    }

    @Test
    void includesMissesInQualityAndRefusalsOnlyInLatency() {
        UUID relevant = UUID.randomUUID();
        UUID irrelevant = UUID.randomUUID();

        var summary = RetrievalMetrics.summarize(List.of(
                RetrievalMetrics.score(Set.of(relevant), List.of(irrelevant, relevant), 30),
                RetrievalMetrics.score(Set.of(relevant), List.of(), 10),
                RetrievalMetrics.score(Set.of(), List.of(irrelevant), 100)));

        assertThat(summary.recall()).isEqualTo(0.5);
        assertThat(summary.mrr()).isEqualTo(0.25);
        assertThat(summary.p50LatencyMs()).isEqualTo(30);
        assertThat(summary.p95LatencyMs()).isEqualTo(100);
    }
}
