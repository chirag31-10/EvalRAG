package com.evalrag.document.controller;

import com.evalrag.document.dto.DocumentIngestRequest;
import com.evalrag.document.dto.DocumentStatusResponse;
import com.evalrag.document.model.DocumentStatus;
import com.evalrag.document.service.DocumentService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    @PostMapping
    public ResponseEntity<DocumentStatusResponse> ingest(@Valid @RequestBody DocumentIngestRequest request) {
        return submission(documents.ingest(request));
    }

    @PutMapping("/{id}")
    public ResponseEntity<DocumentStatusResponse> replace(@PathVariable UUID id,
                                                           @Valid @RequestBody DocumentIngestRequest request) {
        return submission(documents.replace(id, request));
    }

    @GetMapping("/{id}/status")
    public DocumentStatusResponse status(@PathVariable UUID id) {
        return documents.getStatus(id);
    }

    private ResponseEntity<DocumentStatusResponse> submission(DocumentStatusResponse document) {
        if (document.status() == DocumentStatus.READY) {
            return ResponseEntity.ok(document);
        }
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/documents/" + document.documentId() + "/status"))
                .body(document);
    }
}
