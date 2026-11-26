package com.evalrag.document.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkingServiceTest {

    @Test
    void preservesHeadingHierarchyAcrossSkippedLevelsAndIgnoresHeadingsInCode() {
        var chunks = new ChunkingService(400, 50).chunk("""
                # Guide
                Overview
                ### Setup
                ~~~shell
                # A shell comment
                ~~~
                ## Usage
                Instructions
                """);

        assertThat(chunks).extracting(ChunkingService.Chunk::headingPath)
                .containsExactly("Guide", "Guide > Setup", "Guide > Usage");
        assertThat(chunks.get(1).content()).contains("# A shell comment");
    }

    @Test
    void splitsOversizedParagraphsWithoutExceedingTheChunkBudget() {
        var chunks = new ChunkingService(10, 2).chunk("x".repeat(100) + "end");

        assertThat(chunks).hasSizeGreaterThan(1).allSatisfy(chunk -> {
            assertThat(chunk.content().length()).isBetween(1, 40);
            assertThat(chunk.tokenCount()).isBetween(1, 10);
        });
        assertThat(chunks.getLast().content()).endsWith("end");
    }


    @Test
    void preservesFittingFenceAcrossAProseBoundary() {
        String fence = "~~~java\naaaaaaaa\nbbbbbbbb\n~~~";
        var chunks = new ChunkingService(10, 2).chunk("# Setup\n" + "x".repeat(26) + "\n" + fence + "\nMore text");

        assertThat(chunks).anySatisfy(chunk -> assertThat(chunk.content()).contains(fence));
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.tokenCount()).isLessThanOrEqualTo(10));
    }

    @Test
    void oversizedFenceSplitsOnWholeLinesAndKeepsLanguage() {
        var chunks = new ChunkingService(10, 2).chunk("# Setup\n~~~java\n" + "abcdefghij\n".repeat(6) + "~~~");

        var codeChunks = chunks.stream().filter(chunk -> chunk.content().startsWith("~~~java")).toList();
        assertThat(codeChunks).hasSize(3).allSatisfy(chunk -> {
            assertThat(chunk.content()).isEqualTo("~~~java\nabcdefghij\nabcdefghij\n~~~");
            assertThat(chunk.headingPath()).isEqualTo("Setup");
        });
    }

    @Test
    void inlineBackticksDoNotHideSubsequentHeadings() {
        var chunks = new ChunkingService(400, 50).chunk("# Guide\n```inline example```\n## Following\nText");

        assertThat(chunks).extracting(ChunkingService.Chunk::headingPath)
                .containsExactly("Guide", "Guide > Following");
    }

    @Test
    void extractsHtmlHeadingText() {
        var chunks = new ChunkingService(400, 50).chunk("<h2><b>Build</b> &amp; Run</h2>\nInstructions");

        assertThat(chunks).singleElement().satisfies(chunk ->
                assertThat(chunk.headingPath()).isEqualTo("Build & Run"));
    }
}
