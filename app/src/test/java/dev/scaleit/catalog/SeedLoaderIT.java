package dev.scaleit.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.scaleit.IntegrationTestBase;
import dev.scaleit.catalog.SeedLoader.Report;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemSource;
import dev.scaleit.domain.ProblemStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The startup seed loader on a real Postgres: the shipped files, idempotence, bad items and edited problems. */
class SeedLoaderIT extends IntegrationTestBase {

    private static final int SHIPPED_PROBLEMS = 60;

    @Autowired
    SeedLoader loader;
    @Autowired
    ProblemCatalog catalog;
    @Autowired
    ObjectMapper json;

    @TempDir
    Path dir;

    private List<String> shippedSlugs;
    private ObjectNode template;

    @BeforeEach
    void readShippedFiles() throws IOException {
        shippedSlugs = new ArrayList<>();
        for (String file : List.of("01-sde-senior", "02-dbms", "03-ai-engineering-a", "04-ai-engineering-b",
                "05-ai-security-a", "06-ai-security-b", "07-sde-generated")) {
            try (var in = getClass().getResourceAsStream("/seed/problems/" + file + ".json")) {
                assertNotNull(in, file);
                ArrayNode items = (ArrayNode) json.readTree(in);
                items.forEach(n -> shippedSlugs.add(n.get("slug").asText()));
                if (template == null) {
                    template = (ObjectNode) items.get(0).deepCopy();
                }
            }
        }
        removeSeedTestProblems(); // start from "none of the shipped problems exist yet"
    }

    @AfterEach
    void removeSeedTestProblems() {
        // The base class keeps SEED-sourced problems between tests, so clean up what these tests added.
        for (String slug : shippedSlugs) {
            jdbc.update("DELETE FROM problem WHERE slug = ?", slug);
        }
        jdbc.update("DELETE FROM problem WHERE slug LIKE 'seed-test-%'");
    }

    private long published() {
        return jdbc.queryForObject("SELECT count(*) FROM problem WHERE status = 'PUBLISHED'", Long.class);
    }

    private ObjectNode item(String slug) {
        ObjectNode n = template.deepCopy();
        n.put("slug", slug);
        return n;
    }

    private String write(String name, JsonNode content) throws IOException {
        Files.writeString(dir.resolve(name), content.toString());
        return "file:" + dir.toString().replace('\\', '/') + "/*.json";
    }

    @Test
    void loadsEveryShippedProblemIntoAnEmptyCatalogue() {
        assertEquals(SHIPPED_PROBLEMS, shippedSlugs.size());
        long before = published();

        Report report = loader.load(SeedLoader.DEFAULT_LOCATION);

        assertEquals(SHIPPED_PROBLEMS, report.created().size(), "created: " + report);
        assertTrue(report.skipped().isEmpty(), "skipped: " + report.skipped());
        assertEquals(before + SHIPPED_PROBLEMS, published(), "they are on the board straight away");
        assertEquals(SHIPPED_PROBLEMS, catalog.search(new ProblemQuery(null, null, null, null, null, 1), null).total() - before,
                "board total grows by 60");

        for (String slug : shippedSlugs) {
            Problem p = problems.findBySlug(slug).orElseThrow(() -> new AssertionError("missing " + slug));
            assertEquals(ProblemStatus.PUBLISHED, p.getStatus(), slug);
            assertEquals(ProblemSource.SEED, p.getSource(), slug);
            assertNull(p.getCreatedBy(), slug + " has no author");
            assertNull(p.getDryRun(), slug + " needs no dry run");
            assertNotNull(p.getPublishedAt(), slug);
            assertFalse(p.getTags().isEmpty(), slug + " keeps its tags");
        }
        String tag = template.get("tags").get(0).asText();
        assertTrue(catalog.search(new ProblemQuery(null, null, tag, null, null, 1), null).rows().stream()
                .anyMatch(r -> r.slug().equals(template.get("slug").asText())), "filterable by tag on the board");
    }

    @Test
    void aSecondRunChangesNothing() {
        loader.load(SeedLoader.DEFAULT_LOCATION);
        long afterFirst = published();

        Report second = loader.load(SeedLoader.DEFAULT_LOCATION);

        assertEquals(0, second.created().size());
        assertEquals(SHIPPED_PROBLEMS, second.existing().size());
        assertTrue(second.skipped().isEmpty());
        assertEquals(afterFirst, published());
    }

    @Test
    void skipsInvalidItemsAndUnreadableFilesWithoutStoppingTheRest() throws IOException {
        ArrayNode items = json.createArrayNode();
        items.add(item("seed-test-good"));
        ObjectNode badTag = item("seed-test-bad-tag");
        ((ArrayNode) badTag.get("tags")).add("no-such-tag");
        items.add(badTag);
        items.add(item("Not A Slug!"));
        ObjectNode shortPrompt = item("seed-test-short");
        shortPrompt.put("prompt", "too short");
        items.add(shortPrompt);
        items.add(item("seed-test-good-too"));
        Files.writeString(dir.resolve("broken.json"), "{ this is not json");
        String location = write("items.json", items);

        Report report = loader.load(location);

        assertEquals(List.of("seed-test-good", "seed-test-good-too"), report.created());
        assertEquals(4, report.skipped().size(), "3 bad items + 1 unreadable file: " + report.skipped());
        assertTrue(problems.findBySlug("seed-test-good").isPresent());
        assertTrue(problems.findBySlug("seed-test-bad-tag").isEmpty());
        assertTrue(problems.findBySlug("seed-test-short").isEmpty());
    }

    @Test
    void doesNotOverwriteAnExistingProblemThatWasEdited() throws IOException {
        String location = write("one.json", json.createArrayNode().add(item("seed-test-edited")));
        assertEquals(1, loader.load(location).created().size());
        jdbc.update("UPDATE problem SET title = 'Edited by an admin' WHERE slug = 'seed-test-edited'");

        // The file changes too (new title and prompt); neither may reach the existing row.
        ObjectNode changed = item("seed-test-edited");
        changed.put("title", "A different title from the file");
        changed.put("prompt", "A completely different prompt from the file. ".repeat(4));
        Report report = loader.load(write("one.json", json.createArrayNode().add(changed)));

        assertEquals(List.of("seed-test-edited"), report.existing());
        assertTrue(report.created().isEmpty());
        Problem p = problems.findBySlug("seed-test-edited").orElseThrow();
        assertEquals("Edited by an admin", p.getTitle());
        assertFalse(p.getPrompt().contains("completely different"));
    }
}
