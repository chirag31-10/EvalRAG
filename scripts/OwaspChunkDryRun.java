import com.evalrag.document.service.ChunkingService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

class OwaspChunkDryRun {

    private static final Pattern FENCE = Pattern.compile("^ {0,3}(\\x60{3,}|~{3,})(.*)$");

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Supply the path to the vendored cheatsheets directory");
        }

        var chunker = new ChunkingService(400, 50);
        var sizes = new ArrayList<Integer>();
        int files = 0;
        int withoutHeading = 0;
        int overDocumentLimit = 0;
        int fences = 0;
        int oversizedFences = 0;
        int splitFencesThatWouldFit = 0;
        int unclosedFences = 0;

        try (var documents = Files.list(Path.of(args[0]))) {
            for (Path path : documents.filter(Files::isRegularFile)
                    .filter(file -> file.toString().endsWith(".md")).sorted().toList()) {
                files++;
                String content = Files.readString(path);
                var chunks = chunker.chunk(content);
                if (chunks.isEmpty() || chunks.getLast().index() != chunks.size() - 1) {
                    throw new IllegalStateException("Invalid chunk output for " + path.getFileName());
                }
                overDocumentLimit += content.length() > 100_000 ? 1 : 0;
                for (var chunk : chunks) {
                    sizes.add(chunk.tokenCount());
                    withoutHeading += chunk.headingPath() == null ? 1 : 0;
                }

                var blocks = fencedBlocks(content);
                if (blocks.unclosed()) {
                    unclosedFences++;
                    System.out.println("unclosed_fence_file=" + path.getFileName());
                }
                for (String block : blocks.closed()) {
                    fences++;
                    if (block.length() > 400 * 4) {
                        oversizedFences++;
                    } else if (chunks.stream().noneMatch(chunk -> chunk.content().contains(block))) {
                        splitFencesThatWouldFit++;
                    }
                }
            }
        }

        if (files != 38) {
            throw new IllegalStateException("Expected 38 files, found " + files);
        }
        sizes.sort(Integer::compareTo);
        if (sizes.getLast() > 400) {
            throw new IllegalStateException("Chunk exceeds the configured estimate");
        }
        long nearTarget = sizes.stream().filter(size -> size >= 350).count();
        System.out.printf("files=%d chunks=%d heading_paths=%d missing_headings=%d%n",
                files, sizes.size(), sizes.size() - withoutHeading, withoutHeading);
        System.out.printf("estimated_tokens min=%d p50=%d p95=%d max=%d total=%d chunks_at_350_to_400=%d%n",
                sizes.getFirst(), percentile(sizes, .50), percentile(sizes, .95), sizes.getLast(),
                sizes.stream().mapToInt(Integer::intValue).sum(), nearTarget);
        System.out.printf("closed_fences=%d oversized_fences=%d fitting_fences_split=%d files_with_unclosed_fence=%d%n",
                fences, oversizedFences, splitFencesThatWouldFit, unclosedFences);
        System.out.printf("documents_over_api_character_limit=%d%n", overDocumentLimit);
    }

    private static int percentile(List<Integer> sorted, double quantile) {
        return sorted.get((int) Math.ceil(quantile * sorted.size()) - 1);
    }

    private static Fences fencedBlocks(String content) {
        var closed = new ArrayList<String>();
        String marker = null;
        var block = new StringBuilder();
        for (String line : content.split("\\R")) {
            var match = FENCE.matcher(line);
            if (marker == null) {
                if (match.matches() && (match.group(1).charAt(0) == '~' || !match.group(2).contains("`"))) {
                    marker = match.group(1);
                    block.append(line).append('\n');
                }
            } else {
                block.append(line).append('\n');
                if (match.matches() && match.group(1).startsWith(marker) && match.group(2).isBlank()) {
                    closed.add(block.toString().strip());
                    marker = null;
                    block.setLength(0);
                }
            }
        }
        return new Fences(closed, marker != null);
    }

    private record Fences(List<String> closed, boolean unclosed) {}
}
