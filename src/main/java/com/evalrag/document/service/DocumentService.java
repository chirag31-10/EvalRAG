package com.evalrag.document.service;

import com.evalrag.chunk.repository.DocumentChunkRepository;
import com.evalrag.common.exception.DocumentNotFoundException;
import com.evalrag.document.dto.DocumentIngestRequest;
import com.evalrag.document.dto.DocumentStatusResponse;
import com.evalrag.document.model.Document;
import com.evalrag.document.model.DocumentStatus;
import com.evalrag.document.repository.DocumentRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
public class DocumentService {

    private final DocumentRepository documents;
    private final DocumentChunkRepository chunks;
    private final HashService hashes;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    public DocumentService(DocumentRepository documents, DocumentChunkRepository chunks,
                           HashService hashes, JdbcTemplate jdbc, ApplicationEventPublisher events) {
        this.documents = documents;
        this.chunks = chunks;
        this.hashes = hashes;
        this.jdbc = jdbc;
        this.events = events;
    }

    @Transactional
    public DocumentStatusResponse ingest(DocumentIngestRequest request) {
        String hash = hashes.sha256(request.content());
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO documents (id, title, source_uri, content_hash, status)
                VALUES (?, ?, ?, ?, 'PENDING')
                ON CONFLICT (content_hash) DO NOTHING
                """, id, request.title(), request.sourceUri(), hash);
        Document document = inserted == 1
                ? documents.findById(id).orElseThrow()
                : documents.findLockedByContentHash(hash).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.CONFLICT, "Document changed. Retry the submission."));
        if (inserted == 1 || document.getStatus() == DocumentStatus.FAILED) {
            return enqueue(document, request.content());
        }
        return snapshot(document);
    }

    @Transactional
    public DocumentStatusResponse replace(UUID id, DocumentIngestRequest request) {
        Document document = documents.findLockedById(id)
                .orElseThrow(() -> new DocumentNotFoundException(id));
        String hash = hashes.sha256(request.content());
        boolean sameContent = hash.equals(document.getContentHash());
        boolean running = document.getStatus() == DocumentStatus.PENDING
                || document.getStatus() == DocumentStatus.PROCESSING;

        if (running && !sameContent) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Document ingestion is in progress.");
        }
        if (running) {
            return snapshot(document);
        }

        document.setTitle(request.title());
        document.setSourceUri(request.sourceUri());
        document.setContentHash(hash);
        if (sameContent && document.getStatus() == DocumentStatus.READY) {
            return snapshot(document);
        }
        return enqueue(document, request.content());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DocumentStatusResponse getStatus(UUID id) {
        return snapshot(documents.findById(id).orElseThrow(() -> new DocumentNotFoundException(id)));
    }

    private DocumentStatusResponse enqueue(Document document, String content) {
        document.setStatus(DocumentStatus.PENDING);
        documents.flush();
        events.publishEvent(new DocumentIngestionWorker.Accepted(document.getId(), content));
        return DocumentStatusResponse.accepted(document.getId(), document.getStatus(),
                document.getContentHash(), document.getCreatedAt(), document.getUpdatedAt());
    }

    private DocumentStatusResponse snapshot(Document document) {
        return new DocumentStatusResponse(document.getId(), document.getStatus(), document.getContentHash(),
                chunks.countByDocumentId(document.getId()), document.getCreatedAt(), document.getUpdatedAt());
    }
}
