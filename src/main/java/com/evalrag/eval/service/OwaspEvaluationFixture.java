package com.evalrag.eval.service;

import com.evalrag.document.service.HashService;
import com.evalrag.eval.model.QueryType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@Component
@Profile("eval")
public class OwaspEvaluationFixture {

    public static final String NAME = "owasp-backend-v1";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HashService hashes;

    public OwaspEvaluationFixture(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, HashService hashes) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.hashes = hashes;
    }

    Snapshot load(Path path) {
        try {
            return read(path);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Could not read the OWASP fixture or corpus manifest.", ex);
        }
    }

    private Snapshot read(Path path) throws IOException {
        var fixtureText = Files.readString(path);
        var fixture = mapper.readTree(fixtureText);
        var manifest = mapper.readTree(new ClassPathResource("corpus/owasp-backend-v1/manifest.json").getInputStream());
        require(NAME.equals(fixture.path("corpus").asText())
                        && fixture.path("corpus_revision").asText().equals(manifest.path("revision").asText()),
                "OWASP fixture and corpus revision differ.");
        var hashToSource = new LinkedHashMap<String, String>();
        manifest.path("documents").forEach(doc ->
                hashToSource.put(doc.path("sha256").asText(), doc.path("sourceKey").asText()));
        var rows = jdbc.query("""
                SELECT d.content_hash, d.id AS document_id, c.id AS chunk_id, c.chunk_index, c.heading_path, c.content
                FROM documents d JOIN document_chunks c ON c.document_id = d.id
                WHERE d.status = 'READY' AND d.content_hash IN (:hashes)
                ORDER BY d.content_hash, c.chunk_index
                """, Map.of("hashes", hashToSource.keySet()), (rs, row) -> new Chunk(
                hashToSource.get(rs.getString("content_hash")), rs.getObject("document_id", UUID.class),
                rs.getObject("chunk_id", UUID.class), rs.getInt("chunk_index"),
                rs.getString("heading_path"), rs.getString("content")));
        var bySource = new HashMap<String, List<Chunk>>();
        rows.forEach(row -> bySource.computeIfAbsent(row.source(), ignored -> new ArrayList<>()).add(row));
        require(bySource.size() == hashToSource.size(), "The pinned OWASP corpus is not fully READY.");

        var heldSources = new HashSet<String>();
        fixture.path("held_out_source_keys").forEach(item -> heldSources.add(item.asText()));
        var held = mapper.createArrayNode();
        var cases = new ArrayList<Case>();
        var unique = new HashSet<String>();
        for (var row : fixture.path("queries")) {
            String question = row.path("query").asText();
            require(!question.isBlank() && unique.add(question), "Duplicate or empty OWASP query.");
            String split = row.path("split").asText();
            require(split.equals("development") || split.equals("held_out"), "Unknown OWASP split.");
            if (split.equals("held_out")) held.add(row);
            var type = QueryType.valueOf(row.path("category").asText());
            var evidence = new ArrayList<Set<UUID>>();
            for (var label : row.path("evidence")) {
                var id = row.path("id").asText();
                boolean heldOut = split.equals("held_out");
                var equivalents = new LinkedHashSet<>(resolvePassage(label, id, heldOut, heldSources, bySource));
                var alternatives = label.path("equivalent_passages");
                require(alternatives.isMissingNode() || alternatives.isArray(),
                        "OWASP equivalent passages must be an array for " + id);
                for (var alternative : alternatives) {
                    equivalents.addAll(resolvePassage(alternative, id, heldOut, heldSources, bySource));
                }
                evidence.add(equivalents);
            }
            boolean refuse = type == QueryType.OUT_OF_SCOPE;
            require(evidence.isEmpty() == refuse && row.path("should_refuse").asBoolean() == refuse,
                    "Invalid OWASP refusal label.");
            cases.add(new Case(question, type, split, List.copyOf(evidence)));
        }
        require(cases.size() == 72 && held.size() == 18 && hashes.sha256(mapper.writeValueAsString(held))
                        .equals(fixture.path("held_out_sha256").asText()), "The frozen OWASP split changed.");

        var documents = rows.stream().map(Chunk::documentId).distinct().toList();
        var snapshot = hashes.sha256(fixtureText + ":" + rows.stream().map(Chunk::id).toList());
        String description = "OWASP revision " + manifest.path("revision").asText()
                + ", fixture " + fixture.path("version").asText()
                + ", verified 400/50 chunk snapshot, Gemini embedding-001 at 768 dimensions.";
        return new Snapshot(snapshot, description, documents, List.copyOf(cases));
    }


    private List<UUID> resolvePassage(JsonNode label, String id, boolean heldOut, Set<String> heldSources,
                                      Map<String, List<Chunk>> bySource) {
        String source = label.path("expected_document_source").asText();
        String heading = label.path("expected_section_heading").asText();
        String anchor = label.path("evidence_anchor").asText();
        require(!heading.isBlank() && !anchor.isBlank() && heldSources.contains(source) == heldOut,
                "Invalid or cross-split OWASP evidence for " + id);
        var matches = bySource.getOrDefault(source, List.of()).stream()
                .filter(chunk -> heading.equals(chunk.heading()) && chunk.content().contains(anchor)).toList();
        require(!matches.isEmpty() && matches.getLast().index() - matches.getFirst().index() + 1 == matches.size(),
                "Missing or ambiguous OWASP evidence for " + id);
        return matches.stream().map(Chunk::id).toList();
    }

    private void require(boolean condition, String message) {
        if (!condition) throw new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private record Chunk(String source, UUID documentId, UUID id, int index, String heading, String content) {}
    record Case(String question, QueryType type, String split, List<Set<UUID>> evidence) {}
    record Snapshot(String hash, String description, List<UUID> documents, List<Case> cases) {}
}
