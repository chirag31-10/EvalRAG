package com.evalrag.eval.service;

import com.evalrag.eval.model.EvalRun;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public record RetrievalRegressionGate(BigDecimal qualityTolerance, Integer latencyToleranceMs) {

    public static final BigDecimal DEFAULT_QUALITY_TOLERANCE = new BigDecimal("0.02");

    List<Regression> compare(EvalRun baseline, EvalRun current) {
        var regressions = new ArrayList<Regression>();
        checkQuality(regressions, "recallAtK", baseline.getRecallAtK(), current.getRecallAtK());
        checkQuality(regressions, "mrr", baseline.getMrr(), current.getMrr());
        if (latencyToleranceMs != null) {
            checkLatency(regressions, "p50LatencyMs", baseline.getP50LatencyMs(), current.getP50LatencyMs());
            checkLatency(regressions, "p95LatencyMs", baseline.getP95LatencyMs(), current.getP95LatencyMs());
        }
        return List.copyOf(regressions);
    }

    private void checkQuality(List<Regression> regressions, String metric, BigDecimal baseline, BigDecimal actual) {
        BigDecimal minimum = baseline.subtract(qualityTolerance).max(BigDecimal.ZERO);
        if (actual.compareTo(minimum) < 0) {
            regressions.add(new Regression(metric, baseline, actual, minimum));
        }
    }

    private void checkLatency(List<Regression> regressions, String metric, int baseline, int actual) {
        BigDecimal maximum = BigDecimal.valueOf((long) baseline + latencyToleranceMs);
        if (BigDecimal.valueOf(actual).compareTo(maximum) > 0) {
            regressions.add(new Regression(metric, BigDecimal.valueOf(baseline), BigDecimal.valueOf(actual), maximum));
        }
    }

    public record Regression(String metric, BigDecimal baseline, BigDecimal actual, BigDecimal limit) {}
}
