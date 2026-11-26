package com.evalrag.document.service;

import com.google.common.util.concurrent.RateLimiter;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.retry.NonTransientAiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

@Service
public class EmbeddingService {

    private static final int DIMENSIONS = 768;
    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final Pattern RETRY_DELAY = Pattern.compile("\"retryDelay\"\\s*:\\s*\"([0-9]+(?:\\.[0-9]+)?)s\"");

    private final EmbeddingModel model;
    private final int batchSize;
    private final RateLimiter inputRate;
    private final RateLimiter tokenRate;

    public EmbeddingService(EmbeddingModel model, @Value("${evalrag.embedding.batch-size:20}") int batchSize,
                            @Value("${evalrag.embedding.inputs-per-minute:75}") int inputsPerMinute,
                            @Value("${evalrag.embedding.estimated-tokens-per-minute:24000}") int tokensPerMinute) {
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("Embedding batch size must be between 1 and 100");
        }
        this.model = model;
        if (inputsPerMinute < batchSize || tokensPerMinute < 1) {
            throw new IllegalArgumentException("Embedding budgets must cover one batch and a positive token rate");
        }
        this.batchSize = batchSize;
        this.inputRate = RateLimiter.create(inputsPerMinute / 60.0);
        this.tokenRate = RateLimiter.create(tokensPerMinute / 60.0);
    }

    public List<float[]> embedAll(List<String> texts) {
        List<float[]> result = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batchSize) {
            var batch = texts.subList(start, Math.min(start + batchSize, texts.size()));
            var response = callBatch(batch).getResults();
            if (response.size() != batch.size()) {
                throw new IllegalStateException("Embedding response size does not match batch");
            }

            float[][] ordered = new float[batch.size()][];
            // Gemini can omit index zero while retaining the other indexes.
            for (int position = 0; position < response.size(); position++) {
                var embedding = response.get(position);
                Integer reportedIndex = embedding.getIndex();
                int index = reportedIndex == null ? position : reportedIndex;
                if (index < 0 || index >= ordered.length || ordered[index] != null) {
                    throw new IllegalStateException("Invalid or duplicate embedding index " + index
                            + " at response position " + position);
                }

                float[] vector = embedding.getOutput();
                if (vector == null || vector.length != DIMENSIONS) {
                    throw new IllegalStateException("Expected " + DIMENSIONS + " embedding dimensions at index "
                            + index + ", received " + (vector == null ? "no vector" : vector.length));
                }
                ordered[index] = vector;
            }
            result.addAll(Arrays.asList(ordered));
        }
        return result;
    }

    private org.springframework.ai.embedding.EmbeddingResponse callBatch(List<String> batch) {
        int estimatedTokens = batch.stream().mapToInt(text -> Math.max(1, (text.length() + 3) / 4)).sum();
        for (int attempt = 0; ; attempt++) {
            inputRate.acquire(batch.size());
            tokenRate.acquire(estimatedTokens);
            try {
                return model.call(new EmbeddingRequest(batch, null));
            } catch (NonTransientAiException error) {
                String message = error.getMessage();
                if (attempt >= 2 || message == null || !message.startsWith("HTTP 429 -")) {
                    throw error;
                }
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("perday") || lower.contains("per day") || lower.contains("daily")) {
                    throw error;
                }

                var hint = RETRY_DELAY.matcher(message);
                long delayMs = hint.find() ? (long) Math.ceil(Double.parseDouble(hint.group(1)) * 1000)
                        : 2_000L << attempt;
                if (delayMs > 60_000) {
                    throw error;
                }
                log.warn("Embedding rate limited. Retrying paced batch of {} inputs", batch.size());
                try {
                    Thread.sleep(Duration.ofMillis(delayMs + ThreadLocalRandom.current().nextInt(100, 500)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while waiting to retry embeddings", interrupted);
                }
            }
        }
    }
}
