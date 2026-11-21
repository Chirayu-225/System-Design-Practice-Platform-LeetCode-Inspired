package dev.scaleit.grading;

import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.Improvement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Treat the grader's output as untrusted: an LLM sits behind it.
 * Spring is the source of truth for the overall score, so it's recomputed here.
 * Failures are retryable: a fresh LLM call may well produce a valid grade.
 */
public final class GradeValidator {

    public static final Set<String> IMPROVEMENT_KINDS = Set.of("FULL_REWRITE", "STAFF_ADDITIONS", "NONE");

    private GradeValidator() {
    }

    public static void validate(GradeResult g) {
        if (g.dimensions() == null || g.strengths() == null || g.gaps() == null) {
            throw invalid("Grade is missing required fields");
        }

        EnumSet<Dimension> seen = EnumSet.noneOf(Dimension.class);
        for (DimensionScore d : g.dimensions()) {
            Dimension dim = Dimension.fromKey(d.key())
                    .orElseThrow(() -> invalid("Unknown dimension: " + d.key()));
            if (!seen.add(dim)) {
                throw invalid("Duplicate dimension: " + d.key());
            }
            if (d.score() < 0 || d.score() > 10) {
                throw invalid("Score out of range for " + d.key() + ": " + d.score());
            }
            if (d.comment() == null || d.comment().isBlank()) {
                throw invalid("Missing comment for " + d.key());
            }
        }
        if (seen.size() != Dimension.values().length) {
            Set<String> missing = Arrays.stream(Dimension.values())
                    .filter(d -> !seen.contains(d)).map(Dimension::key).collect(Collectors.toSet());
            throw invalid("Missing dimensions: " + missing);
        }
    }

    public static void validate(Improvement imp) {
        if (imp == null || !IMPROVEMENT_KINDS.contains(imp.kind())) {
            throw invalid("Unknown improvement kind: " + (imp == null ? null : imp.kind()));
        }
        boolean hasContent = imp.content() != null && !imp.content().isBlank();
        if (!"NONE".equals(imp.kind()) && !hasContent) {
            throw invalid("Improvement of kind " + imp.kind() + " has no content");
        }
    }

    /** Equal-weighted mean of the dimension scores, one decimal place. */
    public static BigDecimal overall(GradeResult g) {
        double mean = g.dimensions().stream().mapToInt(DimensionScore::score).average().orElse(0);
        return BigDecimal.valueOf(mean).setScale(1, RoundingMode.HALF_UP);
    }

    private static GraderException invalid(String message) {
        return new GraderException("INVALID_GRADE", true, message);
    }
}
