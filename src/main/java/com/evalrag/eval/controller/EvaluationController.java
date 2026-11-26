package com.evalrag.eval.controller;

import com.evalrag.eval.service.OwaspEvaluationFixture;
import com.evalrag.eval.service.RetrievalEvaluationRunner;
import com.evalrag.eval.service.RetrievalRegressionGate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.UUID;

@Profile("eval")
@RestController
public class EvaluationController {

    private final RetrievalEvaluationRunner runner;

    public EvaluationController(RetrievalEvaluationRunner runner) {
        this.runner = runner;
    }

    @PostMapping("/api/v1/evaluations/runs")
    public ResponseEntity<RetrievalEvaluationRunner.Comparison> run(@Valid @RequestBody EvaluationRequest request) {
        var gate = new RetrievalRegressionGate(
                request.qualityTolerance() == null ? RetrievalRegressionGate.DEFAULT_QUALITY_TOLERANCE
                        : request.qualityTolerance(),
                request.latencyToleranceMs());
        int topK = request.topK() == null ? 5 : request.topK();
        boolean scoreGeneration = Boolean.TRUE.equals(request.scoreGeneration());
        var comparison = switch (request.dataset() == null ? "smoke" : request.dataset()) {
            case "smoke" -> runner.run(topK, request.baselineComparisonId(), gate, scoreGeneration);
            case OwaspEvaluationFixture.NAME -> runner.runOwasp(topK, request.baselineComparisonId(), gate, scoreGeneration);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown evaluation dataset.");
        };
        return ResponseEntity.status(Boolean.FALSE.equals(comparison.passed())
                ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.OK).body(comparison);
    }

    public record EvaluationRequest(@Min(1) @Max(20) Integer topK, UUID baselineComparisonId,
                                    @DecimalMin("0") @DecimalMax("1") BigDecimal qualityTolerance,
                                    @Min(0) Integer latencyToleranceMs, Boolean scoreGeneration, String dataset) {}
}
