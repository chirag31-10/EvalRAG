package com.evalrag.document.dto;

import com.evalrag.document.model.DocumentStatus;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Response body for both the ingest endpoint and the status polling endpoint.
 *
 * <p>A single DTO shape serves both use-cases:
 * <ul>
 *   <li>{@code POST /api/v1/documents} — returns this with HTTP 202 (new) or 200 (duplicate).</li>
 *   <li>{@code GET /api/v1/documents/{id}/status} — returns this with HTTP 200.</li>
 * </ul>
 *
 * {@code chunkCount} is null in the 202 response (chunking hasn't happened yet)
 * and populated once status reaches READY.
 */
public record DocumentStatusResponse(
        UUID documentId,
        DocumentStatus status,
        String contentHash,
        Long chunkCount,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
) {
    /** Convenience factory for the initial 202 response (no chunk count yet). */
    public static DocumentStatusResponse accepted(UUID id, DocumentStatus status, String hash,
                                                   OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        return new DocumentStatusResponse(id, status, hash, null, createdAt, updatedAt);
    }
}
