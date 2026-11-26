package com.evalrag.document.service;

import com.evalrag.chunk.model.DocumentChunk;
import com.evalrag.chunk.repository.DocumentChunkRepository;
import com.evalrag.document.model.DocumentStatus;
import com.evalrag.document.repository.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.UUID;

@Service
public class DocumentIngestionWorker {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionWorker.class);

    private final DocumentRepository documents;
    private final DocumentChunkRepository chunks;
    private final ChunkingService chunker;
    private final EmbeddingService embedder;
    private final TransactionTemplate transactions;

    public DocumentIngestionWorker(DocumentRepository documents, DocumentChunkRepository chunks,
                                   ChunkingService chunker, EmbeddingService embedder,
                                   TransactionTemplate transactions) {
        this.documents = documents;
        this.chunks = chunks;
        this.chunker = chunker;
        this.embedder = embedder;
        this.transactions = transactions;
    }

    record Accepted(UUID documentId, String content) {}

    @Async("taskExecutor")
    @TransactionalEventListener
    public void process(Accepted job) {
        UUID id = job.documentId();
        try {
            transactions.executeWithoutResult(tx ->
                    documents.findById(id).orElseThrow().setStatus(DocumentStatus.PROCESSING));

            var sections = chunker.chunk(job.content());
            var embeddings = embedder.embedAll(
                    sections.stream().map(ChunkingService.Chunk::content).toList());

            transactions.executeWithoutResult(tx -> {
                var document = documents.findById(id).orElseThrow();
                var replacements = new ArrayList<DocumentChunk>(sections.size());
                for (int i = 0; i < sections.size(); i++) {
                    var section = sections.get(i);
                    var chunk = new DocumentChunk(document, section.index(), section.content(),
                            section.headingPath(), section.tokenCount());
                    chunk.setEmbedding(embeddings.get(i));
                    replacements.add(chunk);
                }

                chunks.deleteAllByDocumentId(id);
                chunks.saveAll(replacements);
                document.setStatus(DocumentStatus.READY);
            });
        } catch (RuntimeException error) {
            log.error("Ingestion failed for document {}", id, error);
            transactions.executeWithoutResult(tx ->
                    documents.findById(id).orElseThrow().setStatus(DocumentStatus.FAILED));
        }
    }
}
