package dev.scaleit.grading;

import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.Improvement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Treat the grader's output as untrusted: an LLM sits behind it.
 * Spring is the source of truth for the overall score, so it's recomputed here.
 * Failures are retryable: a fresh LLM call may well produce a valid grade.
 */
public final class GradeValidator {

    public static final Set<String> IMPROVEMENT_KINDS = Set.of("FULL_REWRITE", "STAFF_ADDITIONS", "NONE");

    /** Weight range from grading-contract.json "weighting"; GradingContract checks they agree at startup. */
    public static final int MIN_WEIGHT = 0;
    public static final int MAX_WEIGHT = 5;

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
        return overall(g, null);
    }

    /**
     * Weighted mean: sum(weight * score) / sum(weight), one decimal, half up (contract v3 "weighting").
     * Exact integer arithmetic, so it gives the same digit as grader/app/scoring.py for every input.
     * Null weights mean weight 1 everywhere, which is how attempts graded before V4 were scored.
     */
    public static BigDecimal overall(GradeResult g, Map<String, Integer> weights) {
        Map<String, Integer> w = weights == null ? equalWeights() : validateWeights(weights);
        long weighted = 0;
        long total = 0;
        for (DimensionScore d : g.dimensions()) {
            int wt = w.get(d.key());
            weighted += (long) wt * d.score();
            total += wt;
        }
        return BigDecimal.valueOf(weighted).divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    /** Every dimension exactly once, integers MIN_WEIGHT..MAX_WEIGHT, at least one above zero. */
    public static Map<String, Integer> validateWeights(Map<String, Integer> weights) {
        Set<String> expected = Arrays.stream(Dimension.values()).map(Dimension::key).collect(Collectors.toSet());
        if (!weights.keySet().equals(expected)) {
            throw new IllegalArgumentException("weights must name each dimension exactly once " + expected
                    + ", got " + weights.keySet());
        }
        int sum = 0;
        for (Map.Entry<String, Integer> e : weights.entrySet()) {
            Integer v = e.getValue();
            if (v == null || v < MIN_WEIGHT || v > MAX_WEIGHT) {
                throw new IllegalArgumentException("weight for " + e.getKey() + " must be "
                        + MIN_WEIGHT + "-" + MAX_WEIGHT + ", got " + v);
            }
            sum += v;
        }
        if (sum == 0) {
            throw new IllegalArgumentException("at least one weight must be above zero");
        }
        return weights;
    }

    private static Map<String, Integer> equalWeights() {
        Map<String, Integer> w = new HashMap<>();
        for (Dimension d : Dimension.values()) {
            w.put(d.key(), 1);
        }
        return w;
    }

    private static GraderException invalid(String message) {
        return new GraderException("INVALID_GRADE", true, message);
    }
}
