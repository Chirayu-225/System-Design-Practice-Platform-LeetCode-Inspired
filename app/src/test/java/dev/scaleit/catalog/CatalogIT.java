package dev.scaleit.catalog;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.auth.UserService;
import dev.scaleit.catalog.ProblemReviewService.InvalidProblemException;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemContent;
import dev.scaleit.domain.ProblemSource;
import dev.scaleit.domain.ProblemStatus;
import dev.scaleit.domain.Role;
import dev.scaleit.grading.GraderResponses;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** The catalogue on a real Postgres: full-text search, tags, paging, per-user progress and the publishing gate. */
@AutoConfigureMockMvc
class CatalogIT extends IntegrationTestBase {

    @Autowired
    ProblemCatalog catalog;
    @Autowired
    ProblemReviewService review;
    @Autowired
    UserService users;
    @Autowired
    MockMvc mvc;

    private String board(String qs) throws Exception {
        MvcResult r = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/problems" + qs))
                .andReturn();
        assertEquals(200, r.getResponse().getStatus(), qs);
        assertTrue(String.valueOf(r.getResponse().getContentType()).startsWith("text/html"), qs);
        return r.getResponse().getContentAsString();
    }

    @Test
    void unknownFilterValuesAreIgnoredNotRejected() throws Exception {
        for (String qs : List.of("?level=BOGUS", "?category=BOGUS", "?tag=bogus", "?progress=BOGUS",
                "?level=BOGUS&category=BOGUS&tag=bogus&progress=BOGUS")) {
            assertTrue(board(qs).contains("/problems/library-management-db"), qs + " shows the unfiltered board");
        }
        String filtered = board("?level=BOGUS&category=DBMS");
        assertTrue(filtered.contains("/problems/library-management-db"));
        assertFalse(filtered.contains("/problems/url-shortener"), "a valid category still filters");
    }

    @Test
    void boardShowsNoTotalProblemCount() throws Exception {
        for (String qs : List.of("", "?category=DBMS", "?tag=caching")) {
            String html = board(qs);
            assertTrue(html.contains("Choose a problem"), qs);
            assertFalse(html.matches("(?s).*Choose a problem\\s*(<[^>]*>\\s*)*\\(\\d+\\).*"), qs + ": no count in the heading");
            assertFalse(html.contains("class=\"stat\"><div class=\"num\">12</div><div class=\"lbl\">Problems"), qs);
            assertFalse(html.matches("(?s).*<div class=\"lbl\">Problems</div>.*"), qs + ": no Problems tile");
            assertFalse(html.contains("class=\"count mono\""), qs + ": no numbers on the tag chips");
        }
    }

    @Test
    void searchesTagsAndPagesPublishedProblemsOnly() {
        assertEquals(12, catalog.search(new ProblemQuery(null, null, null, null, null, 1), null).total());
        assertEquals(2, catalog.search(new ProblemQuery(null, null, "rag", null, null, 1), null).total());
        assertTrue(catalog.search(new ProblemQuery(null, null, null, "payments", null, 1), null).rows().stream()
                .anyMatch(r -> r.slug().equals("multi-region-payments-ledger")));
        assertEquals(0, catalog.search(new ProblemQuery(null, null, null, "%", null, 1), null).total(), "LIKE is escaped");

        for (int i = 0; i < 30; i++) {
            Problem p = review.createDraft(content("Paging problem " + i), ProblemSource.ADMIN, null);
            review.publish(p.getId());
        }
        review.createDraft(content("Still a draft"), ProblemSource.ADMIN, null);

        CatalogPage first = catalog.search(new ProblemQuery(null, null, null, null, null, 1), null);
        assertEquals(42, first.total(), "drafts are not listed");
        assertEquals(ProblemQuery.PAGE_SIZE, first.rows().size());
        CatalogPage clamped = catalog.search(new ProblemQuery(null, null, null, null, null, 99), null);
        assertEquals(2, clamped.page());
        assertEquals(17, clamped.rows().size());
    }

    @Test
    void progressIsPerUser() {
        AppUser alice = users.register("alice", "alice-pass-123", Role.USER);
        AppUser bob = users.register("bob", "bob-pass-12345", Role.USER);
        Problem library = problem(LIBRARY);
        Attempt a = attempts.saveAndFlush(new Attempt(library, ANSWER, UUID.randomUUID(), alice.getId()));
        tx.executeWithoutResult(s -> {
            Attempt fresh = attempts.findById(a.getId()).orElseThrow();
            fresh.markGraded(new GradeResult(List.of(new DimensionScore("requirements", 8, "ok")), List.of(), List.of(),
                    "stub", "v"), new BigDecimal("8.0"), 0, 0);
            attempts.saveAndFlush(fresh);
        });

        assertEquals(List.of(LIBRARY), slugs(new ProblemQuery(null, null, null, null, Progress.SOLVED, 1), alice.getId()));
        assertEquals(11, catalog.search(new ProblemQuery(null, null, null, null, Progress.NEW, 1), alice.getId()).total());
        assertEquals(0, catalog.search(new ProblemQuery(null, null, null, null, Progress.SOLVED, 1), bob.getId()).total());
    }

    @Test
    void aiAndUserProblemsNeedAPassingDryRunToPublish() {
        AppUser alice = users.register("alice", "alice-pass-123", Role.USER);
        Problem submitted = review.submitByUser(content("Feature flag service"), alice.getId());
        assertEquals(ProblemStatus.IN_REVIEW, submitted.getStatus());
        assertThrows(InvalidProblemException.class, () -> review.publish(submitted.getId()));

        // A rubric that gives the weak answer a high score fails the dry run and stays unpublishable.
        when(grader.grade(any(), anyString())).thenReturn(grade(8));
        assertFalse(review.dryRun(submitted.getId()).passed());
        assertThrows(InvalidProblemException.class, () -> review.publish(submitted.getId()));

        when(grader.grade(any(), anyString())).thenReturn(grade(2));
        assertTrue(review.dryRun(submitted.getId()).passed());
        assertEquals(ProblemStatus.PUBLISHED, review.publish(submitted.getId()).getStatus());
    }

    @Test
    void usersCanOnlyHaveAFewSubmissionsWaiting() {
        AppUser alice = users.register("alice", "alice-pass-123", Role.USER);
        for (int i = 0; i < ProblemReviewService.MAX_OPEN_SUBMISSIONS; i++) {
            review.submitByUser(content("Submission " + i), alice.getId());
        }
        assertThrows(InvalidProblemException.class, () -> review.submitByUser(content("One too many"), alice.getId()));
    }

    private List<String> slugs(ProblemQuery q, Long userId) {
        return catalog.search(q, userId).rows().stream().map(CatalogPage.Row::slug).toList();
    }

    private static ProblemContent content(String title) {
        ProblemContent valid = ProblemValidatorTest.valid();
        return new ProblemContent(title, Category.SDE, valid.level(), valid.prompt(), valid.rubric(), valid.tags());
    }

    private static GraderResponses.Grade grade(int score) {
        List<DimensionScore> dims = List.of("requirements", "architecture", "data_model", "scalability", "tradeoffs",
                "reliability_security").stream().map(k -> new DimensionScore(k, score, "c")).toList();
        return new GraderResponses.Grade(dims, List.of(), List.of(), "stub", "v", null);
    }
}
