package com.evalrag.answer.model;

import java.util.List;
import java.util.UUID;

public record AnswerResponse(String answer, List<Citation> citations, boolean unanswerable) {

    public static AnswerResponse insufficientEvidence() {
        return new AnswerResponse("The indexed documents do not provide enough evidence to answer this question.",
                List.of(), true);
    }

    public record Citation(int source, UUID chunkId, UUID documentId, String headingPath, String quote) {}
}
