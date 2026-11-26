package com.evalrag.chunk.repository;

import com.evalrag.chunk.model.DocumentChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Repository for {@link DocumentChunk} entities.
 *
 * Ranked retrieval is handled by the JDBC search repository.
 */
@Repository
public interface DocumentChunkRepository extends JpaRepository<DocumentChunk, UUID> {

    /** Counts chunks belonging to a document — used in the status endpoint. */
    long countByDocumentId(UUID documentId);

    /**
     * Atomically removes all chunks for a document before re-chunking on update.
     * Called inside a transaction by the ingestion service so that the document
     * never has a partial set of chunks visible to concurrent readers.
     */
    @Modifying
    @Query("DELETE FROM DocumentChunk c WHERE c.document.id = :documentId")
    void deleteAllByDocumentId(@Param("documentId") UUID documentId);
}
