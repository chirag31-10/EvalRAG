package com.evalrag.document.controller;

import com.evalrag.common.exception.GlobalExceptionHandler;
import com.evalrag.document.dto.DocumentStatusResponse;
import com.evalrag.document.model.DocumentStatus;
import com.evalrag.document.service.DocumentService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class DocumentControllerTest {

    @Test
    void statusIsAvailableOnStatusPathAndWrongPathReturns405() throws Exception {
        var id = UUID.randomUUID();
        var documents = mock(DocumentService.class);
        when(documents.getStatus(id)).thenReturn(
                new DocumentStatusResponse(id, DocumentStatus.READY, "hash", 2L, null, null));
        var mvc = MockMvcBuilders.standaloneSetup(new DocumentController(documents))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/v1/documents/{id}", id))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "PUT"));

        mvc.perform(get("/api/v1/documents/{id}/status", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.chunkCount").value(2));
    }
}
