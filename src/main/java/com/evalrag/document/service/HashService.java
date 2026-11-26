package com.evalrag.document.service;

import com.google.common.hash.Hashing;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * Computes a SHA-256 hex digest of raw document content.
 *
 * <h2>Role in the ingestion pipeline</h2>
 * The hash is the idempotency key for deduplication:
 * <pre>
 *   hash = SHA-256(content)
 *   if documents.content_hash = hash → return existing document (200 OK)
 *   else                            → create new document (202 Accepted)
 * </pre>
 *
 * <h2>Why SHA-256?</h2>
 * <ul>
 *   <li>Collision-resistant: two different documents will not share a hash
 *       in any realistic scenario (2^-128 collision probability).</li>
 *   <li>Fixed 64-character hex output: fits in a CHAR/VARCHAR(64) column.</li>
 *   <li>Fast: Guava's implementation runs in native code (~500 MB/s on JVM).</li>
 * </ul>
 *
 * <h2>Alternative considered</h2>
 * MD5 is faster but cryptographically broken (collision attacks exist).
 * We use SHA-256 so the hash is also a content integrity fingerprint.
 */
@Service
public class HashService {

    /**
     * Returns the lowercase SHA-256 hex digest of the given content string.
     * Always 64 characters long, deterministic for the same input.
     */
    public String sha256(String content) {
        return Hashing.sha256()
                .hashString(content, StandardCharsets.UTF_8)
                .toString();
    }
}
