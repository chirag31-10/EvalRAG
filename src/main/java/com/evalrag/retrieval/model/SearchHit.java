package com.evalrag.retrieval.model;

import java.util.UUID;

public record SearchHit(UUID chunkId, UUID documentId, int chunkIndex, String headingPath,
                        String content, double score) {

    public SearchHit withScore(double newScore) {
        return new SearchHit(chunkId, documentId, chunkIndex, headingPath, content, newScore);
    }
}
