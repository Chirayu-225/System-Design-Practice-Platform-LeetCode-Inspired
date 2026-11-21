package dev.scaleit.grading;

import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.Improvement;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GradeValidatorTest {

    private static List<DimensionScore> allDimensions(int score) {
        return new ArrayList<>(Arrays.stream(Dimension.values())
                .map(d -> new DimensionScore(d.key(), score, "ok"))
                .toList());
    }

    private static GradeResult grade(List<DimensionScore> dims) {
        return new GradeResult(dims, List.of("s"), List.of("g"), "test-model", "v-test");
    }

    @Test
    void acceptsWellFormedGrade() {
        GradeResult g = grade(allDimensions(7));
        assertDoesNotThrow(() -> GradeValidator.validate(g));
        assertEquals(new BigDecimal("7.0"), GradeValidator.overall(g));
    }

    @Test
    void computesMeanRoundedToOneDecimal() {
        List<DimensionScore> dims = allDimensions(8);
        dims.set(0, new DimensionScore(Dimension.REQUIREMENTS.key(), 9, "ok")); // 49 / 6 = 8.1666
        assertEquals(new BigDecimal("8.2"), GradeValidator.overall(grade(dims)));
    }

    @Test
    void rejectsOutOfRangeScoreAsRetryable() {
        List<DimensionScore> dims = allDimensions(5);
        dims.set(2, new DimensionScore(Dimension.DATA_MODEL.key(), 11, "inflated"));
        GraderException e = assertThrows(GraderException.class, () -> GradeValidator.validate(grade(dims)));
        assertEquals("INVALID_GRADE", e.code());
        assertTrue(e.retryable(), "a fresh LLM call may produce a valid grade");
    }

    @Test
    void rejectsMissingUnknownOrUncommentedDimensions() {
        List<DimensionScore> missing = allDimensions(5);
        missing.remove(0);
        assertThrows(GraderException.class, () -> GradeValidator.validate(grade(missing)));

        List<DimensionScore> unknown = allDimensions(5);
        unknown.set(0, new DimensionScore("vibes", 10, "?"));
        assertThrows(GraderException.class, () -> GradeValidator.validate(grade(unknown)));

        List<DimensionScore> blank = allDimensions(5);
        blank.set(0, new DimensionScore(Dimension.REQUIREMENTS.key(), 5, " "));
        assertThrows(GraderException.class, () -> GradeValidator.validate(grade(blank)));
    }

    @Test
    void validatesImprovements() {
        assertDoesNotThrow(() -> GradeValidator.validate(new Improvement("NONE", null)));
        assertDoesNotThrow(() -> GradeValidator.validate(new Improvement("FULL_REWRITE", "## Better")));
        assertThrows(GraderException.class, () -> GradeValidator.validate(new Improvement("FULL_REWRITE", " ")));
        assertThrows(GraderException.class, () -> GradeValidator.validate(new Improvement("SOMETHING", "x")));
    }
}
