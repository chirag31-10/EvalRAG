package com.evalrag.chunk.model;

import com.evalrag.document.model.Document;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * JPA entity for the {@code document_chunks} table.
 *
 * <p>Each chunk is a semantically coherent passage produced by the
 * heading-aware chunking pipeline. It carries:
 * <ul>
 *   <li>the raw text ({@code content})</li>
 *   <li>a 768-dimensional dense embedding vector ({@code embedding})</li>
 *   <li>a pre-computed {@code tsvector} for full-text search (maintained
 *       automatically by the DB trigger from migration 002-5)</li>
 *   <li>a {@code headingPath} breadcrumb for citation display</li>
 * </ul>
 *
 * <h2>pgvector type mapping</h2>
 * Hibernate does not natively understand PostgreSQL's {@code VECTOR(768)} type.
 * We map the {@code embedding} field as a {@code float[]} in Java and annotate
 * it with {@code @JdbcTypeCode(SqlTypes.VECTOR)} so the pgvector JDBC
 * extension handles serialisation. The pgvector library registers a custom
 * {@code PGvector} JDBC type that Spring Boot auto-detects via pgvector's
 * {@code PGvectorHibernateDialect} contribution.
 *
 * <h2>tsvector</h2>
 * The {@code tsv} column is populated by the DB trigger; we never write to it
 * from the application. It is mapped as {@code String} with
 * {@code SqlTypes.OTHER} purely so Hibernate validates the column's existence.
 * We use {@code insertable = false, updatable = false} to prevent Hibernate
 * from ever including it in INSERT/UPDATE statements.
 */
@Entity
@Table(name = "document_chunks")
public class DocumentChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    /**
     * Owning document. Loaded lazily — retrieval queries need the chunk
     * content and heading, not the full document body.
     */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    /** Zero-based position within the parent document. */
    @Column(name = "chunk_index", nullable = false)
    private int chunkIndex;

    @Column(name = "content", nullable = false)
    private String content;

    /** E.g. "§1 Introduction > §1.3 Configuration". Null for flat documents. */
    @Column(name = "heading_path")
    private String headingPath;

    /**
     * Approximate token count (characters / 4). Stored to allow the
     * generation layer to enforce prompt-budget limits without retokenising.
     */
    @Column(name = "token_count")
    private Integer tokenCount;

    /**
     * 768-dimensional dense embedding from {@code text-embedding-004}.
     * Mapped to PostgreSQL's {@code VECTOR(768)} via the pgvector JDBC extension.
     */
    @Column(name = "embedding", columnDefinition = "VECTOR(768)")
    @JdbcTypeCode(SqlTypes.VECTOR)
    private float[] embedding;

    /**
     * Pre-computed full-text search vector. Maintained by DB trigger.
     * Never set by application code — hence insertable=false, updatable=false.
     */
    @Column(name = "tsv", insertable = false, updatable = false,
            columnDefinition = "TSVECTOR")
    @JdbcTypeCode(SqlTypes.OTHER)
    private String tsv;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @PrePersist
    void prePersist() {
        this.createdAt = OffsetDateTime.now();
    }

    // ── Constructors ──────────────────────────────────────────────────────────

    protected DocumentChunk() {
        // JPA required
    }

    public DocumentChunk(Document document, int chunkIndex, String content,
                         String headingPath, Integer tokenCount) {
        this.document = document;
        this.chunkIndex = chunkIndex;
        this.content = content;
        this.headingPath = headingPath;
        this.tokenCount = tokenCount;
    }

    // ── Getters & Setters ─────────────────────────────────────────────────────

    public UUID getId() { return id; }

    public Document getDocument() { return document; }

    public int getChunkIndex() { return chunkIndex; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getHeadingPath() { return headingPath; }
    public void setHeadingPath(String headingPath) { this.headingPath = headingPath; }

    public Integer getTokenCount() { return tokenCount; }
    public void setTokenCount(Integer tokenCount) { this.tokenCount = tokenCount; }

    public float[] getEmbedding() { return embedding; }
    public void setEmbedding(float[] embedding) { this.embedding = embedding; }

    public String getTsv() { return tsv; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
}
