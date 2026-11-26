package com.evalrag.answer.service;

import com.evalrag.eval.model.RetrievalStrategy;
import com.evalrag.retrieval.model.SearchHit;
import com.evalrag.retrieval.service.RetrievalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GroundedAnswerServiceTest {

    private final RetrievalService retrieval = mock(RetrievalService.class);
    private final ChatModel chat = mock(ChatModel.class);
    private final GroundedAnswerService service = new GroundedAnswerService(retrieval, chat, new ObjectMapper());
    private final SearchHit hit = new SearchHit(UUID.randomUUID(), UUID.randomUUID(), 0, "Webhook Idempotency",
            "Store the provider event ID under a unique constraint.", 1);

    @Test
    void resolvesModelCitationsToRetrievedChunkMetadata() {
        reply("""
                {"answer":"Use a unique constraint [1].","citations":[
                 {"source":1,"quote":"under a unique constraint"}],"unanswerable":false}
                """);

        var result = service.answer("question", 5);

        assertThat(result.unanswerable()).isFalse();
        assertThat(result.answer()).isEqualTo("Use a unique constraint [1].");
        assertThat(result.citations()).singleElement().satisfies(citation -> {
            assertThat(citation.chunkId()).isEqualTo(hit.chunkId());
            assertThat(citation.documentId()).isEqualTo(hit.documentId());
            assertThat(citation.headingPath()).isEqualTo(hit.headingPath());
            assertThat(citation.quote()).isEqualTo("under a unique constraint");
        });
    }

    @Test
    void restoresOmittedMarkersFromValidatedSources() {
        reply("""
                {"answer":"Use a unique constraint.","citations":[
                 {"source":1,"quote":"under a unique constraint"}],"unanswerable":false}
                """);

        var result = service.answer("question", 5);

        assertThat(result.answer()).isEqualTo("Use a unique constraint. [1]");
        assertThat(result.citations()).singleElement().satisfies(citation ->
                assertThat(citation.chunkId()).isEqualTo(hit.chunkId()));
    }

    @Test
    void skipsGenerationWhenRetrievalReturnsNoEvidence() {
        when(retrieval.search("question", 5, RetrievalStrategy.HYBRID_RRF)).thenReturn(List.of());

        assertThat(service.answer("question", 5).unanswerable()).isTrue();
        verifyNoInteractions(chat);
    }

    @Test
    void returnsRefusalForInsufficientRetrievedEvidence() {
        reply("""
                {"answer":"","citations":[],"unanswerable":true}
                """);

        var result = service.answer("question", 5);
        assertThat(result.unanswerable()).isTrue();
        assertThat(result.citations()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"answer\":\"Fake source [2]\",\"citations\":[{\"source\":2,\"quote\":\"provider\"}],\"unanswerable\":false}",
            "{\"answer\":\"Fake quote [1]\",\"citations\":[{\"source\":1,\"quote\":\"invented quote\"}],\"unanswerable\":false}",
            "{\"answer\":\"Wrong marker [2]\",\"citations\":[{\"source\":1,\"quote\":\"provider\"}],\"unanswerable\":false}",
            "{\"answer\":\"\",\"citations\":[],\"unanswerable\":true} {}",
            "{\"answer\":\"\",\"citations\":[],\"unanswerable\":false,\"unanswerable\":true}",
            "{\"answer\":\"\",\"citations\":[],\"unanswerable\":\"true\"}"
    })
    void rejectsInvalidJsonOrCitations(String raw) {
        reply(raw);

        assertThatThrownBy(() -> service.answer("question", 5))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void reportsProviderOverloadAsServiceUnavailable() {
        when(retrieval.search("question", 5, RetrievalStrategy.HYBRID_RRF)).thenReturn(List.of(hit));
        when(chat.call(any(Prompt.class))).thenThrow(new TransientAiException("HTTP 503"));

        assertThatThrownBy(() -> service.answer("question", 5))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private void reply(String raw) {
        when(retrieval.search("question", 5, RetrievalStrategy.HYBRID_RRF)).thenReturn(List.of(hit));
        when(chat.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(raw)))));
    }
}
