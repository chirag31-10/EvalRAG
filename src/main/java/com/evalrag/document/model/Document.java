package com.evalrag.document.model;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * JPA entity for the {@code documents} table.
 *
 * <p>Represents a user-uploaded document before and after the ingestion pipeline
 * processes it into {@link com.evalrag.chunk.model.DocumentChunk} records.
 *
 * <p>The {@code contentHash} field (SHA-256 hex) is the idempotency key: if two
 * uploads produce the same hash the second request is treated as a duplicate and
 * the existing document is returned without re-processing.
 *
 * <p>{@code status} follows the state machine:
 * <pre>
 *   PENDING → PROCESSING → READY
 *                       ↘ FAILED
 * </pre>
 */
@Entity
@Table(name = "documents")
public class Document {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "source_uri")
    private String sourceUri;

    /**
     * SHA-256 hex digest of the raw document content.
     * Unique constraint enforced at the DB level (see migration 001).
     */
    @Column(name = "content_hash", nullable = false, unique = true, length = 64)
    private String contentHash;

    /**
     * Processing lifecycle state. Stored as TEXT in the DB with a CHECK constraint.
     * Using an enum here (with EnumType.STRING) keeps the Java side type-safe while
     * remaining forward-compatible — adding a new state only requires a Liquibase
     * migration to update the CHECK constraint, not a column type change.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private DocumentStatus status = DocumentStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    void prePersist() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    // ── Constructors ──────────────────────────────────────────────────────────

    protected Document() {
        // JPA required
    }

    public Document(String title, String sourceUri, String contentHash) {
        this.title = title;
        this.sourceUri = sourceUri;
        this.contentHash = contentHash;
        this.status = DocumentStatus.PENDING;
    }

    // ── Getters & Setters ─────────────────────────────────────────────────────

    public UUID getId() { return id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getSourceUri() { return sourceUri; }
    public void setSourceUri(String sourceUri) { this.sourceUri = sourceUri; }

    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }

    public DocumentStatus getStatus() { return status; }
    public void setStatus(DocumentStatus status) { this.status = status; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
}
