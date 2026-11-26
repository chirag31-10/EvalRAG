package com.evalrag.retrieval.service;

import com.evalrag.document.service.EmbeddingService;
import com.evalrag.eval.model.RetrievalStrategy;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.repository.ChunkSearchRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.*;

class RetrievalServiceTest {

    private static final UUID DOCUMENT = UUID.randomUUID();

    @Test
    void creditsSharedHitsAndBreaksTiesByChunkId() {
        SearchHit first = hit(1);
        SearchHit second = hit(2);
        SearchHit shared = hit(3);

        var hits = RetrievalService.fuse(List.of(second, shared), List.of(first, shared), 3);

        assertThat(hits).extracting(SearchHit::chunkId)
                .containsExactly(shared.chunkId(), first.chunkId(), second.chunkId());
        assertThat(hits.getFirst().score()).isCloseTo(2.0 / 62, within(1e-12));
        assertThat(RetrievalService.fuse(List.of(second, shared), List.of(first, shared), 1))
                .containsExactly(hits.getFirst());
    }

    @Test
    void lexicalOnlyUsesNoEmbeddings() {
        var repository = mock(ChunkSearchRepository.class);
        var embeddings = mock(EmbeddingService.class);
        var service = new RetrievalService(repository, embeddings, Runnable::run);
        when(repository.lexical("pgvector", 5)).thenReturn(List.of(hit(1)));

        assertThat(service.search("pgvector", 5, RetrievalStrategy.LEXICAL_ONLY)).containsExactly(hit(1));
        verifyNoInteractions(embeddings);
        verify(repository).lexical("pgvector", 5);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void vectorOnlyEmbedsTheQueryWithoutRunningLexicalSearch() {
        var repository = mock(ChunkSearchRepository.class);
        var embeddings = mock(EmbeddingService.class);
        var service = new RetrievalService(repository, embeddings, Runnable::run);
        float[] vector = new float[768];
        when(embeddings.embedAll(List.of("cosine search"))).thenReturn(List.of(vector));
        when(repository.vector(vector, 5)).thenReturn(List.of(hit(2)));

        assertThat(service.search("cosine search", 5, RetrievalStrategy.VECTOR_ONLY))
                .containsExactly(hit(2));
        verify(repository).vector(vector, 5);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void hybridUsesBothBranchesAndReturnsAvailableCandidatesWhenOneIsEmpty() {
        var repository = mock(ChunkSearchRepository.class);
        var embeddings = mock(EmbeddingService.class);
        var service = new RetrievalService(repository, embeddings, Runnable::run);
        float[] vector = new float[768];
        when(embeddings.embedAll(List.of("cosine search"))).thenReturn(List.of(vector));
        when(repository.vector(vector, 20)).thenReturn(List.of(hit(2)));
        when(repository.lexical("cosine search", 20)).thenReturn(List.of());

        assertThat(service.search("cosine search", 5, RetrievalStrategy.HYBRID_RRF))
                .extracting(SearchHit::chunkId).containsExactly(hit(2).chunkId());
        verify(repository).lexical("cosine search", 20);
        verify(repository).vector(vector, 20);
    }

    private SearchHit hit(int id) {
        return new SearchHit(new UUID(0, id), DOCUMENT, id, null, "Hit " + id, 1);
    }
}
