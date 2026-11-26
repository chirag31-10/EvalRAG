package com.evalrag.document.model;

/**
 * Lifecycle states for the document ingestion pipeline.
 *
 * <pre>
 *   PENDING     → Document row created, async task queued.
 *   PROCESSING  → Chunking + embedding batch in progress.
 *   READY       → All chunks embedded and indexed; document is queryable.
 *   FAILED      → An unrecoverable error occurred during ingestion.
 *                 The error detail is logged; the document can be re-submitted.
 * </pre>
 */
public enum DocumentStatus {
    PENDING,
    PROCESSING,
    READY,
    FAILED
}
