package com.evalrag.document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/documents}.
 *
 * <p>All validation is enforced at the controller boundary via {@code @Valid}.
 * Failures are caught by {@link com.evalrag.common.exception.GlobalExceptionHandler}
 * and returned as RFC 7807 ProblemDetail with HTTP 400.
 */
public record DocumentIngestRequest(

        @NotBlank(message = "title must not be blank")
        @Size(max = 500, message = "title must not exceed 500 characters")
        String title,

        /**
         * Optional URI identifying the original source (URL, file path, etc.).
         * Stored for citation context only — not used in retrieval.
         */
        String sourceUri,

        @NotBlank(message = "content must not be blank")
        @Size(max = 100_000, message = "content must not exceed 100000 characters")
        String content
) {}
