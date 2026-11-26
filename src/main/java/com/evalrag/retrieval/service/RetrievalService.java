package com.evalrag.retrieval.service;

import com.evalrag.document.service.EmbeddingService;
import com.evalrag.eval.model.RetrievalStrategy;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.repository.ChunkSearchRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Service
public class RetrievalService {

    private static final int RRF_CONSTANT = 60;
    private static final int MIN_HYBRID_CANDIDATES = 20;

    private final ChunkSearchRepository repository;
    private final EmbeddingService embeddings;
    private final Executor executor;

    public RetrievalService(ChunkSearchRepository repository, EmbeddingService embeddings,
                            @Qualifier("taskExecutor") Executor executor) {
        this.repository = repository;
        this.embeddings = embeddings;
        this.executor = executor;
    }

    public List<SearchHit> search(String query, int topK, RetrievalStrategy strategy) {
        return switch (strategy) {
            case LEXICAL_ONLY -> repository.lexical(query, topK);
            case VECTOR_ONLY -> vectorSearch(query, topK);
            case HYBRID_RRF -> hybridSearch(query, topK);
        };
    }

    public List<SearchHit> search(String query, int topK, RetrievalStrategy strategy, List<UUID> documentIds) {
        if (documentIds.isEmpty()) {
            return List.of();
        }
        return switch (strategy) {
            case LEXICAL_ONLY -> repository.lexical(query, topK, documentIds);
            case VECTOR_ONLY -> vectorSearch(query, topK, documentIds);
            case HYBRID_RRF -> {
                int candidates = Math.max(MIN_HYBRID_CANDIDATES, 2 * topK);
                var lexical = CompletableFuture.supplyAsync(
                        () -> repository.lexical(query, candidates, documentIds), executor);
                yield fuse(vectorSearch(query, candidates, documentIds), lexical.join(), topK);
            }
        };
    }

    private List<SearchHit> vectorSearch(String query, int limit, List<UUID> documentIds) {
        float[] embedding = embeddings.embedAll(List.of(query)).getFirst();
        return repository.vector(embedding, limit, documentIds);
    }

    private List<SearchHit> vectorSearch(String query, int limit) {
        float[] embedding = embeddings.embedAll(List.of(query)).getFirst();
        return repository.vector(embedding, limit);
    }

    private List<SearchHit> hybridSearch(String query, int topK) {
        int candidates = Math.max(MIN_HYBRID_CANDIDATES, 2 * topK);
        var lexical = CompletableFuture.supplyAsync(() -> repository.lexical(query, candidates), executor);
        var vector = vectorSearch(query, candidates);
        return fuse(vector, lexical.join(), topK);
    }

    static List<SearchHit> fuse(List<SearchHit> vector, List<SearchHit> lexical, int topK) {
        Map<UUID, SearchHit> fused = new HashMap<>();
        addRanks(fused, vector);
        addRanks(fused, lexical);
        return fused.values().stream()
                .sorted(Comparator.comparingDouble(SearchHit::score).reversed().thenComparing(SearchHit::chunkId))
                .limit(topK)
                .toList();
    }

    private static void addRanks(Map<UUID, SearchHit> fused, List<SearchHit> hits) {
        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            double contribution = 1.0 / (RRF_CONSTANT + i + 1);
            fused.merge(hit.chunkId(), hit.withScore(contribution),
                    (existing, incoming) -> existing.withScore(existing.score() + incoming.score()));
        }
    }
}
