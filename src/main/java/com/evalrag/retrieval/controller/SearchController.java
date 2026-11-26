package com.evalrag.retrieval.controller;

import com.evalrag.eval.model.RetrievalStrategy;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.service.RetrievalService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    private final RetrievalService retrieval;

    public SearchController(RetrievalService retrieval) {
        this.retrieval = retrieval;
    }

    @PostMapping
    public SearchResponse search(@Valid @RequestBody SearchRequest request) {
        int topK = request.topK() == null ? 5 : request.topK();
        RetrievalStrategy strategy = request.strategy() == null ? RetrievalStrategy.HYBRID_RRF : request.strategy();
        long start = System.nanoTime();
        List<SearchHit> hits = retrieval.search(request.query().strip(), topK, strategy);
        return new SearchResponse(strategy, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), hits);
    }

    public record SearchRequest(@NotBlank @Size(max = 1_000) String query,
                                @Min(1) @Max(20) Integer topK,
                                RetrievalStrategy strategy) {}

    public record SearchResponse(RetrievalStrategy strategy, long latencyMs, List<SearchHit> hits) {}
}
