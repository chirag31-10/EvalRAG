package com.evalrag.eval.service;

import com.evalrag.document.service.HashService;
import com.evalrag.eval.repository.*;
import com.evalrag.retrieval.service.RetrievalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RetrievalEvaluationRunnerTest {

    @ParameterizedTest
    @CsvSource({"backend-smoke-v1,10", "backend-smoke-v2,16"})
    void requiresExactReadyFixtureBeforeCallingRetrievalOrWritingResults(String fixture, int count) throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.query(anyString(), anyMap(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any()))
                .thenReturn(List.of());
        var retrieval = mock(RetrievalService.class);
        var transactions = mock(TransactionTemplate.class);
        var runner = new RetrievalEvaluationRunner(retrieval, new HashService(), jdbc, transactions,
                mock(EvalDatasetRepository.class), mock(EvalQueryRepository.class), mock(EvalRunRepository.class),
                mock(EvalRunResultRepository.class), mock(GenerationScorer.class), new ObjectMapper(),
                new ClassPathResource("eval/" + fixture + ".json"), mock(OwaspEvaluationFixture.class), "unused");

        assertThatThrownBy(() -> runner.run(5, null, new RetrievalRegressionGate(RetrievalRegressionGate.DEFAULT_QUALITY_TOLERANCE, null), false)).isInstanceOfSatisfying(ResponseStatusException.class, error -> {
            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getReason()).contains("fixture document pool");
        });

        verifyNoInteractions(retrieval, transactions);
        verify(jdbc).query(anyString(), argThat((Map<String, ?> params) ->
                ((java.util.Collection<?>) params.get("hashes")).size() == count),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any());
    }
}
