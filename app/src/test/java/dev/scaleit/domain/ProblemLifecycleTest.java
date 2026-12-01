package dev.scaleit.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProblemLifecycleTest {

    static ProblemContent content(String title) {
        Rubric r = new Rubric(List.of("a point", "b point", "c point"), List.of("x vs y"), List.of("no keys"),
                "Learner level: a clear basic design.", Map.of("requirements", 1, "architecture", 1, "data_model", 1,
                "scalability", 1, "tradeoffs", 1, "reliability_security", 1));
        return new ProblemContent(title, Category.SDE, Level.LEARNER, "p".repeat(100), r, Set.of("caching"));
    }

    static Problem draft() {
        return new Problem("slug", content("Title one"), ProblemSource.AI, null, ProblemStatus.DRAFT);
    }

    @Test
    void newProblemsCannotStartPublished() {
        assertThrows(IllegalArgumentException.class,
                () -> new Problem("s", content("T"), ProblemSource.ADMIN, null, ProblemStatus.PUBLISHED));
    }

    @Test
    void editingClearsTheDryRun() {
        Problem p = draft();
        p.recordDryRun(new DryRun(new BigDecimal("2.0"), new BigDecimal("4.0"), true, "stub", Instant.now()));
        assertNotNull(p.getDryRun());
        p.updateContent(content("Title two"));
        assertNull(p.getDryRun(), "a dry run of the old rubric says nothing about the new one");
        assertEquals("Title two", p.getTitle());
    }

    @Test
    void publishedProblemsAreFrozen() {
        Problem p = draft();
        p.publish();
        assertNotNull(p.getPublishedAt());
        assertThrows(IllegalStateException.class, () -> p.updateContent(content("Changed")));
        assertThrows(IllegalStateException.class, () -> p.reject("late"));
        p.archive();
        assertTrue(p.isArchived());
        assertNotNull(p.getArchivedAt(), "archived_at must agree with the status (DB check)");
    }

    @Test
    void rejectedProblemsCanBeReopenedAsDrafts() {
        Problem p = draft();
        p.reject("  too vague  ");
        assertEquals("too vague", p.getReviewNote());
        assertThrows(IllegalStateException.class, p::publish);
        p.reopen();
        assertEquals(ProblemStatus.DRAFT, p.getStatus());
    }

    @Test
    void onlyAiAndUserProblemsNeedADryRun() {
        assertTrue(ProblemSource.AI.requiresDryRun());
        assertTrue(ProblemSource.USER.requiresDryRun());
        assertFalse(ProblemSource.ADMIN.requiresDryRun());
        assertFalse(ProblemSource.SEED.requiresDryRun());
    }
}
