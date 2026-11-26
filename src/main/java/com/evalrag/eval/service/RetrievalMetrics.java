package com.evalrag.eval.service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class RetrievalMetrics {

    private RetrievalMetrics() {}

    static Observation score(Set<UUID> relevant, List<UUID> retrieved, int latencyMs) {
        var matched = new HashSet<UUID>();
        Integer firstRank = null;
        for (int i = 0; i < retrieved.size(); i++) {
            UUID id = retrieved.get(i);
            if (relevant.contains(id) && matched.add(id) && firstRank == null) {
                firstRank = i + 1;
            }
        }
        Double recall = relevant.isEmpty() ? null : (double) matched.size() / relevant.size();
        return new Observation(retrieved, firstRank, recall, latencyMs);
    }

    static Observation scoreGroups(List<Set<UUID>> evidence, List<UUID> retrieved, int latencyMs) {
        if (evidence.isEmpty()) {
            return new Observation(retrieved, null, null, latencyMs);
        }

        int matched = 0;
        Integer first = null;
        for (var equivalents : evidence) {
            for (int index = 0; index < retrieved.size(); index++) {
                if (equivalents.contains(retrieved.get(index))) {
                    matched++;
                    int rank = index + 1;
                    first = first == null ? rank : Math.min(first, rank);
                    break;
                }
            }
        }
        return new Observation(retrieved, first, (double) matched / evidence.size(), latencyMs);
    }

    static Summary summarize(List<Observation> observations) {
        var scored = observations.stream().filter(o -> o.recall() != null).toList();
        double recall = scored.stream().mapToDouble(Observation::recall).average().orElseThrow();
        double mrr = scored.stream()
                .mapToDouble(o -> o.firstRank() == null ? 0 : 1.0 / o.firstRank()).average().orElseThrow();
        var latencies = observations.stream().mapToInt(Observation::latencyMs).sorted().toArray();
        return new Summary(recall, mrr, percentile(latencies, 0.50), percentile(latencies, 0.95));
    }

    private static int percentile(int[] sorted, double percentile) {
        return sorted[(int) Math.ceil(percentile * sorted.length) - 1];
    }

    record Observation(List<UUID> retrieved, Integer firstRank, Double recall, int latencyMs) {}

    record Summary(double recall, double mrr, int p50LatencyMs, int p95LatencyMs) {}
}
