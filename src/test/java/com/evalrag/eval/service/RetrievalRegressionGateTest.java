package com.evalrag.eval.service;

import com.evalrag.eval.model.EvalRun;
import com.evalrag.eval.model.RetrievalStrategy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class RetrievalRegressionGateTest {

    @Test
    void allowsDropsAtToleranceAndReportsLargerDrops() {
        var gate = new RetrievalRegressionGate(new BigDecimal("0.02"), null);

        var regressions = gate.compare(run("0.80", "0.70", 100, 200), run("0.78", "0.67", 900, 1200));

        assertThat(regressions).containsExactly(new RetrievalRegressionGate.Regression(
                "mrr", new BigDecimal("0.70"), new BigDecimal("0.67"), new BigDecimal("0.68")));
    }

    @Test
    void checksLatencyOnlyWhenBudgetIsSupplied() {
        var gate = new RetrievalRegressionGate(BigDecimal.ZERO, 50);

        var regressions = gate.compare(run("0.80", "0.70", 100, 200), run("0.81", "0.70", 150, 251));

        assertThat(regressions).containsExactly(new RetrievalRegressionGate.Regression(
                "p95LatencyMs", BigDecimal.valueOf(200), BigDecimal.valueOf(251), BigDecimal.valueOf(250)));
    }

    private EvalRun run(String recall, String mrr, int p50, int p95) {
        var run = new EvalRun(null, RetrievalStrategy.HYBRID_RRF, 5);
        run.setRecallAtK(new BigDecimal(recall));
        run.setMrr(new BigDecimal(mrr));
        run.setP50LatencyMs(p50);
        run.setP95LatencyMs(p95);
        return run;
    }
}
