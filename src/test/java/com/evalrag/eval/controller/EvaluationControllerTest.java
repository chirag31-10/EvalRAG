package com.evalrag.eval.controller;

import com.evalrag.common.exception.GlobalExceptionHandler;
import com.evalrag.eval.service.RetrievalEvaluationRunner;
import com.evalrag.eval.service.RetrievalRegressionGate;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EvaluationControllerTest {

    @Test
    void returns429WhenTheProviderExhaustsItsQuota() throws Exception {
        var runner = mock(RetrievalEvaluationRunner.class);
        when(runner.run(5, null, new RetrievalRegressionGate(RetrievalRegressionGate.DEFAULT_QUALITY_TOLERANCE, null), true))
                .thenThrow(new NonTransientAiException("HTTP 429 - quota exceeded"));
        var mvc = MockMvcBuilders.standaloneSetup(new EvaluationController(runner))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(post("/api/v1/evaluations/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scoreGeneration\":true}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.detail").value("The model provider's request quota was exceeded. Retry after the quota resets."));
    }

    @Test
    void reportsRegressionAs422WithPersistedComparisonId() throws Exception {
        var baseline = UUID.randomUUID();
        var comparison = UUID.randomUUID();
        var runner = mock(RetrievalEvaluationRunner.class);
        when(runner.run(5, baseline, new RetrievalRegressionGate(RetrievalRegressionGate.DEFAULT_QUALITY_TOLERANCE, null), false))
                .thenReturn(new RetrievalEvaluationRunner.Comparison(comparison, "backend-smoke-v1",
                        UUID.randomUUID(), 5, 16, 12, baseline, false, List.of()));
        var mvc = MockMvcBuilders.standaloneSetup(new EvaluationController(runner)).build();

        mvc.perform(post("/api/v1/evaluations/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineComparisonId\":\"" + baseline + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.comparisonId").value(comparison.toString()));
    }
}
