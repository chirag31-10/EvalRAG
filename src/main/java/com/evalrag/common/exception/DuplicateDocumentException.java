package com.evalrag.common.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when an ingest request arrives with a content hash that already maps
 * to a document in READY status. The caller should use the existing document.
 */
@ResponseStatus(HttpStatus.OK)
public class DuplicateDocumentException extends RuntimeException {

    private final String existingDocumentId;
    private final String contentHash;

    public DuplicateDocumentException(String existingDocumentId, String contentHash) {
        super("Document already exists with hash: " + contentHash);
        this.existingDocumentId = existingDocumentId;
        this.contentHash = contentHash;
    }

    public String getExistingDocumentId() { return existingDocumentId; }
    public String getContentHash() { return contentHash; }
}
