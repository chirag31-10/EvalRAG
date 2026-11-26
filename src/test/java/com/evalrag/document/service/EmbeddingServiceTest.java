package com.evalrag.document.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.retry.NonTransientAiException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;

class EmbeddingServiceTest {

    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private final EmbeddingService service = new EmbeddingService(model, 2, 60_000, 60_000);

    @Test
    void restoresInputOrderAcrossBatches() {
        float[] first = new float[768];
        float[] second = new float[768];
        float[] third = new float[768];
        when(model.call(any(EmbeddingRequest.class))).thenReturn(
                new EmbeddingResponse(List.of(new Embedding(second, 1), new Embedding(first, 0))),
                new EmbeddingResponse(List.of(new Embedding(third, 0))));

        assertThat(service.embedAll(List.of("one", "two", "three"))).containsExactly(first, second, third);
    }

    @Test
    void usesResponseOrderWhenBatchOmitsIndexes() {
        float[] first = new float[768];
        float[] second = new float[768];
        second[0] = 1;
        when(model.call(any(EmbeddingRequest.class))).thenReturn(
                new EmbeddingResponse(List.of(new Embedding(first, null), new Embedding(second, null))));

        assertThat(service.embedAll(List.of("one", "two"))).containsExactly(first, second);
    }

    @Test
    void acceptsGeminiBatchWithOmittedZeroIndex() {
        float[] first = new float[768];
        float[] second = new float[768];
        second[0] = 1;
        when(model.call(any(EmbeddingRequest.class))).thenReturn(
                new EmbeddingResponse(List.of(new Embedding(first, null), new Embedding(second, 1))));

        assertThat(service.embedAll(List.of("one", "two"))).containsExactly(first, second);
    }

    @Test
    void rejectsDuplicateIndexWhenAnIndexIsOmitted() {
        when(model.call(any(EmbeddingRequest.class))).thenReturn(
                new EmbeddingResponse(List.of(new Embedding(new float[768], 1), new Embedding(new float[768], null))));

        assertThatThrownBy(() -> service.embedAll(List.of("one", "two")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index");
    }


    @Test
    void retriesTemporary429WithoutDroppingTheBatch() {
        var vector = new float[768];
        when(model.call(any(EmbeddingRequest.class)))
                .thenThrow(new NonTransientAiException("HTTP 429 - [{\"retryDelay\":\"0s\"}]"))
                .thenReturn(new EmbeddingResponse(List.of(new Embedding(vector, 0))));

        assertThat(service.embedAll(List.of("one"))).containsExactly(vector);
        verify(model, times(2)).call(any(EmbeddingRequest.class));
    }

    @Test
    void doesNotRetryDailyQuotaExhaustion() {
        var error = new NonTransientAiException("HTTP 429 - RequestPerDay quota exceeded");
        when(model.call(any(EmbeddingRequest.class))).thenThrow(error);

        assertThatThrownBy(() -> service.embedAll(List.of("one"))).isSameAs(error);
        verify(model).call(any(EmbeddingRequest.class));
    }

    @Test
    void rejectsWrongVectorDimensionsBeforePersistence() {
        when(model.call(any(EmbeddingRequest.class))).thenReturn(
                new EmbeddingResponse(List.of(new Embedding(new float[3], 0))));

        assertThatThrownBy(() -> service.embedAll(List.of("one")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Expected 768 embedding dimensions at index 0, received 3");
    }
}
