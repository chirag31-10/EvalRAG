package com.evalrag.document.service;

import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class ChunkingService {

    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^ {0,3}(#{1,6})\\s+(.+)$");
    private static final Pattern HTML_HEADING = Pattern.compile("(?i)^\\s*<h([1-6])\\b[^>]*>(.+)</h\\1>\\s*$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");

    private final int maxCharacters;
    private final int overlapCharacters;

    public ChunkingService(@Value("${evalrag.chunking.max-chunk-tokens:400}") int maxTokens,
                           @Value("${evalrag.chunking.overlap-tokens:50}") int overlapTokens) {
        if (maxTokens < 2 || maxTokens > 500 || overlapTokens < 0 || overlapTokens >= maxTokens / 2) {
            throw new IllegalArgumentException("Invalid chunk size or overlap");
        }
        maxCharacters = maxTokens * 4;
        overlapCharacters = overlapTokens * 4;
    }

    public List<Chunk> chunk(String content) {
        List<Chunk> chunks = new ArrayList<>();
        List<Heading> path = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        List<FencedBlock> fences = new ArrayList<>();
        String openFence = null;
        String openingLine = null;
        int fenceStart = 0;

        for (String line : content.split("\\R", -1)) {
            var fence = FENCE.matcher(line);
            if (fence.matches()) {
                String marker = fence.group(1);
                if (openFence == null && (marker.charAt(0) == '~' || !fence.group(2).contains("`"))) {
                    openFence = marker;
                    openingLine = line;
                    fenceStart = body.length();
                } else if (openFence != null && marker.startsWith(openFence) && fence.group(2).isBlank()) {
                    fences.add(new FencedBlock(fenceStart, body.length() + line.length(),
                            body.length(), openingLine, openFence));
                    openFence = null;
                }
            }

            Heading heading = openFence == null ? heading(line) : null;
            if (heading == null) {
                body.append(line).append('\n');
                continue;
            }

            appendSection(chunks, path, body.toString(), fences);
            body.setLength(0);
            fences.clear();
            while (!path.isEmpty() && path.getLast().level() >= heading.level()) {
                path.removeLast();
            }
            path.add(heading);
            body.append(heading.text()).append('\n');
        }
        if (openFence != null) {
            int end = body.toString().stripTrailing().length();
            fences.add(new FencedBlock(fenceStart, end, end, openingLine, openFence));
        }
        appendSection(chunks, path, body.toString(), fences);
        return chunks;
    }

    private void appendSection(List<Chunk> chunks, List<Heading> path, String body, List<FencedBlock> fences) {
        String headingPath = path.isEmpty() ? null : String.join(" > ", path.stream().map(Heading::text).toList());
        String section = body.stripTrailing();
        int start = 0;
        while (start < section.length()) {
            FencedBlock starting = fenceAt(fences, start + 1);
            if (starting != null && start == starting.start() && starting.end() - start > maxCharacters) {
                appendOversizedFence(chunks, section, headingPath, starting);
                start = starting.end();
                continue;
            }

            int limit = Math.min(start + maxCharacters, section.length());
            int end = limit;
            if (end < section.length()) {
                int minimumEnd = start + maxCharacters / 2;
                int paragraph = section.lastIndexOf("\n\n", end - 1);
                if (paragraph >= minimumEnd) {
                    end = paragraph;
                } else {
                    while (end > minimumEnd && !Character.isWhitespace(section.charAt(end))) {
                        end--;
                    }
                    if (end == minimumEnd) {
                        end = start + maxCharacters;
                    }
                }
                end = characterBoundary(section, end);
            }

            FencedBlock cut = fenceAt(fences, end);
            boolean stoppedBeforeFence = false;
            if (cut != null) {
                if (cut.end() <= limit) {
                    end = cut.end();
                } else {
                    end = cut.start();
                    stoppedBeforeFence = true;
                }
            }
            addChunk(chunks, section.substring(start, end), headingPath);
            if (end == section.length()) {
                break;
            }
            int next = stoppedBeforeFence ? end : characterBoundary(section, end - overlapCharacters);
            FencedBlock overlap = fenceAt(fences, next);
            start = overlap == null ? next : overlap.end();
        }
    }

    private FencedBlock fenceAt(List<FencedBlock> fences, int offset) {
        for (var fence : fences) {
            if (offset > fence.start() && offset < fence.end()) {
                return fence;
            }
        }
        return null;
    }

    private void appendOversizedFence(List<Chunk> chunks, String section, String headingPath, FencedBlock fence) {
        int budget = maxCharacters - fence.opening().length() - fence.marker().length() - 2;
        if (budget < 2) {
            // A pathological delimiter or info line may itself exceed the chunk budget.
            for (int start = fence.start(); start < fence.end();) {
                int end = characterBoundary(section, Math.min(start + maxCharacters, fence.end()));
                addChunk(chunks, section.substring(start, end), headingPath);
                start = end;
            }
            return;
        }

        int start = Math.min(fence.start() + fence.opening().length() + 1, fence.bodyEnd());
        while (start < fence.bodyEnd()) {
            int end = Math.min(start + budget, fence.bodyEnd());
            if (end < fence.bodyEnd()) {
                int lineEnd = section.lastIndexOf('\n', end - 1);
                end = lineEnd >= start ? lineEnd + 1 : characterBoundary(section, end);
            }
            String code = section.substring(start, end);
            addChunk(chunks, fence.opening() + "\n" + code + (code.endsWith("\n") ? "" : "\n") + fence.marker(),
                    headingPath);
            start = end;
        }
    }

    private void addChunk(List<Chunk> chunks, String raw, String headingPath) {
        String text = raw.strip();
        if (!text.isEmpty()) {
            chunks.add(new Chunk(chunks.size(), text, headingPath, (text.length() + 3) / 4));
        }
    }

    private int characterBoundary(String text, int offset) {
        return offset < text.length() && Character.isLowSurrogate(text.charAt(offset)) ? offset - 1 : offset;
    }

    private Heading heading(String line) {
        var markdown = MARKDOWN_HEADING.matcher(line);
        if (markdown.matches()) {
            String text = markdown.group(2).replaceFirst("\\s+#+\\s*$", "").strip();
            return text.isEmpty() ? null : new Heading(markdown.group(1).length(), text);
        }
        var html = HTML_HEADING.matcher(line);
        if (html.matches()) {
            String text = Jsoup.parseBodyFragment(html.group(2)).text();
            return text.isEmpty() ? null : new Heading(Integer.parseInt(html.group(1)), text);
        }
        return null;
    }

    public record Chunk(int index, String content, String headingPath, int tokenCount) {}

    private record Heading(int level, String text) {}

    private record FencedBlock(int start, int end, int bodyEnd, String opening, String marker) {}
}
