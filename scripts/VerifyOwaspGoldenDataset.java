import com.evalrag.document.service.ChunkingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public class VerifyOwaspGoldenDataset {

    private static final Path CORPUS = Path.of("src/main/resources/corpus/owasp-backend-v1");
    private static final Path DATASET = Path.of("src/test/resources/eval/golden_dataset.json");
    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        verify(null);
    }

    public static void verify(DataSource dataSource) throws Exception {
        var manifest = JSON.readTree(Files.readString(CORPUS.resolve("manifest.json")));
        var dataset = JSON.readTree(Files.readString(DATASET));
        require(dataset.path("corpus").asText().equals(manifest.path("corpus").asText())
                && dataset.path("corpus_revision").asText().equals(manifest.path("revision").asText()),
                "Fixture does not match the pinned manifest");

        var sources = new HashMap<String, String>();
        var local = new HashMap<String, List<IndexedChunk>>();
        var chunker = new ChunkingService(400, 50);
        for (var doc : manifest.path("documents")) {
            var key = doc.path("sourceKey").asText();
            var path = CORPUS.resolve(doc.path("path").asText());
            var hash = doc.path("sha256").asText();
            require(hash.equals(sha256(Files.readAllBytes(path))), "Source hash changed: " + key);
            require(sources.put(hash, key) == null, "Duplicate document content hash: " + key);
            local.put(key, chunker.chunk(Files.readString(path)).stream()
                    .map(c -> new IndexedChunk(c.index(), c.headingPath(), c.content())).toList());
        }

        Map<String, List<IndexedChunk>> chunks = dataSource == null ? local : loadNeon(dataSource, sources);
        require(local.equals(chunks), "Indexed corpus differs from the pinned 400/50 chunk snapshot");

        var heldSources = new HashSet<String>();
        dataset.path("held_out_source_keys").forEach(key -> heldSources.add(key.asText()));
        require(heldSources.size() == 6 && sources.values().containsAll(heldSources), "Invalid held-out sources");
        var heldRows = JSON.createArrayNode();
        var ids = new HashSet<String>();
        var questions = new HashSet<String>();
        var counts = new HashMap<String, Integer>();
        var heldCounts = new HashMap<String, Integer>();
        int labels = 0;
        int alternatePassages = 0;

        for (var query : dataset.path("queries")) {
            var id = query.path("id").asText();
            var text = query.path("query").asText();
            require(!id.isBlank() && ids.add(id) && !text.isBlank() && questions.add(text),
                    "Missing or duplicate case: " + id);
            var category = query.path("category").asText();
            var split = query.path("split").asText();
            boolean held = split.equals("held_out");
            require(held || split.equals("development"), "Unknown split for " + id);
            counts.merge(category, 1, Integer::sum);
            if (held) {
                heldRows.add(query);
                heldCounts.merge(category, 1, Integer::sum);
            }
            boolean refuse = category.equals("OUT_OF_SCOPE");
            JsonNode evidence = query.path("evidence");
            require(query.path("should_refuse").isBoolean() && query.path("should_refuse").asBoolean() == refuse
                            && evidence.isArray() && evidence.isEmpty() == refuse,
                    "Invalid refusal or evidence for " + id);
            require(!category.equals("MULTI_CONSTRAINT") || evidence.size() >= 2,
                    "Multi-constraint query has fewer than two evidence items: " + id);

            var distinctEvidence = new HashSet<JsonNode>();
            for (var label : evidence) {
                validatePassage(label, id, held, distinctEvidence, heldSources, chunks);
                var alternatives = label.path("equivalent_passages");
                require(alternatives.isMissingNode() || alternatives.isArray(), "Invalid alternatives for " + id);
                for (var alternative : alternatives) {
                    validatePassage(alternative, id, held, distinctEvidence, heldSources, chunks);
                    alternatePassages++;
                }
                labels++;
            }
        }

        require(counts.equals(Map.of("EXACT_MATCH", 25, "CONCEPTUAL", 25, "MULTI_CONSTRAINT", 12, "OUT_OF_SCOPE", 10)),
                "Unexpected category totals: " + counts);
        require(heldCounts.equals(Map.of("EXACT_MATCH", 6, "CONCEPTUAL", 6, "MULTI_CONSTRAINT", 3, "OUT_OF_SCOPE", 3)),
                "Unexpected held-out category totals: " + heldCounts);
        require(sha256(JSON.writeValueAsBytes(heldRows)).equals(dataset.path("held_out_sha256").asText()),
                "Frozen held-out content changed");

        System.out.printf("OWASP_LABELS_VERIFIED mode=%s sources=%d chunks=%d queries=%d evidence=%d alternatives=%d heldOut=%d%n",
                dataSource == null ? "local" : "neon", chunks.size(),
                chunks.values().stream().mapToInt(List::size).sum(), ids.size(), labels, alternatePassages, heldRows.size());
    }

    private static void validatePassage(JsonNode label, String id, boolean held, HashSet<JsonNode> distinctEvidence,
                                        HashSet<String> heldSources, Map<String, List<IndexedChunk>> chunks) {
        String source = label.path("expected_document_source").asText();
        String heading = label.path("expected_section_heading").asText();
        String anchor = label.path("evidence_anchor").asText();
        require(!heading.isBlank() && !anchor.isBlank() && distinctEvidence.add(label)
                        && chunks.containsKey(source) && heldSources.contains(source) == held,
                "Invalid or cross-split evidence: " + id);
        var matches = chunks.get(source).stream()
                .filter(chunk -> heading.equals(chunk.heading()) && chunk.text().contains(anchor))
                .map(IndexedChunk::index).sorted().toList();
        require(!matches.isEmpty() && matches.getLast() - matches.getFirst() + 1 == matches.size(),
                "Missing or ambiguous evidence for " + id + " in " + source + ": " + heading);
    }

    private static Map<String, List<IndexedChunk>> loadNeon(DataSource dataSource, Map<String, String> sources)
            throws Exception {
        var chunks = new HashMap<String, List<IndexedChunk>>();
        try (var connection = dataSource.getConnection()) {
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement("""
                    SELECT d.content_hash, c.chunk_index, c.heading_path, c.content
                    FROM documents d JOIN document_chunks c ON c.document_id = d.id
                    WHERE d.status = 'READY' AND d.content_hash = ANY (?)
                    ORDER BY d.content_hash, c.chunk_index
                    """)) {
                var hashes = connection.createArrayOf("varchar", sources.keySet().toArray(String[]::new));
                try {
                    statement.setArray(1, hashes);
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) {
                            String key = sources.get(rows.getString("content_hash"));
                            chunks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new IndexedChunk(
                                    rows.getInt("chunk_index"), rows.getString("heading_path"),
                                    rows.getString("content")));
                        }
                    }
                } finally {
                    hashes.free();
                }
            }
        }
        return chunks;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void require(boolean condition, String error) {
        if (!condition) throw new IllegalStateException(error);
    }

    private record IndexedChunk(int index, String heading, String text) {}
}
