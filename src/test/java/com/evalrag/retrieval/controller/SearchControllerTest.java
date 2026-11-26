package com.evalrag.retrieval.controller;

import com.evalrag.common.exception.GlobalExceptionHandler;
import com.evalrag.eval.model.RetrievalStrategy;
import com.evalrag.retrieval.service.RetrievalService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SearchControllerTest {

    private final RetrievalService retrieval = mock(RetrievalService.class);
    private final org.springframework.test.web.servlet.MockMvc mvc =
            MockMvcBuilders.standaloneSetup(new SearchController(retrieval))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .build();

    @Test
    void defaultsToHybridAndFiveResults() throws Exception {
        when(retrieval.search("pgvector", 5, RetrievalStrategy.HYBRID_RRF)).thenReturn(List.of());

        mvc.perform(post("/api/v1/search").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":" pgvector "}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("HYBRID_RRF"))
                .andExpect(jsonPath("$.latencyMs").isNumber())
                .andExpect(jsonPath("$.hits").isEmpty());
        verify(retrieval).search("pgvector", 5, RetrievalStrategy.HYBRID_RRF);
    }

    @Test
    void rejectsBlankQueryAndUnboundedTopK() throws Exception {
        mvc.perform(post("/api/v1/search").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":" ", "topK":21}
                                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(retrieval);
    }
}
