package com.evalrag.eval.model;

/**
 * Classification of a golden evaluation query.
 *
 * <ul>
 *   <li>{@code EXACT_MATCH} — the answer can be found verbatim in one chunk.
 *       Tests lexical retrieval quality and exact answer reproduction.</li>
 *   <li>{@code CONCEPTUAL} — the answer requires semantic understanding.
 *       Tests whether vector retrieval captures paraphrase and synonym relationships.</li>
 *   <li>{@code OUT_OF_SCOPE} — the question has no answer in the corpus.
 *       Tests whether the generation layer correctly raises the {@code unanswerable} flag
 *       rather than hallucinating.</li>
 * </ul>
 */
public enum QueryType {
    EXACT_MATCH,
    CONCEPTUAL,
    MULTI_CONSTRAINT,
    OUT_OF_SCOPE
}
