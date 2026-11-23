package dev.scaleit.grading;

import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.Improvement;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scaleit.domain.Rubric;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    // ---------- contract v3: weighted overall score ----------

    private static Map<String, Integer> weights(int... w) {
        Map<String, Integer> m = new HashMap<>();
        Dimension[] dims = Dimension.values();
        for (int i = 0; i < dims.length; i++) {
            m.put(dims[i].key(), w[i]);
        }
        return m;
    }

    private static JsonNode contract() throws Exception {
        try (InputStream in = new ClassPathResource("contract/grading-contract.json").getInputStream()) {
            return new ObjectMapper().readTree(in);
        }
    }

    @Test
    void matchesEveryContractVector() throws Exception {
        JsonNode vectors = contract().path("weighting").path("vectors");
        assertTrue(vectors.size() >= 5, "contract should carry the shared test vectors");
        for (JsonNode v : vectors) {
            BigDecimal expected = new BigDecimal(v.path("overall").asText());
            BigDecimal actual = GradeValidator.overall(
                    dev.scaleit.config.GradingContractTestAccess.grade(v),
                    dev.scaleit.config.GradingContractTestAccess.weights(v));
            assertEquals(0, expected.compareTo(actual), v.path("name").asText());
        }
    }

    @Test
    void roundsExactHalvesUpLikeThePythonGrader() {
        // 145 / 20 = 7.25 exactly: half-up gives 7.3 (Python's round() would give 7.2)
        List<DimensionScore> dims = new ArrayList<>();
        int[] scores = {8, 7, 7, 7, 7, 8};
        Dimension[] all = Dimension.values();
        for (int i = 0; i < all.length; i++) {
            dims.add(new DimensionScore(all[i].key(), scores[i], "ok"));
        }
        assertEquals(new BigDecimal("7.3"), GradeValidator.overall(grade(dims), weights(4, 4, 4, 4, 3, 1)));
    }

    @Test
    void zeroWeightDimensionDoesNotCount() {
        List<DimensionScore> dims = allDimensions(6);
        dims.set(3, new DimensionScore(Dimension.SCALABILITY.key(), 0, "not expected at this level"));
        assertEquals(new BigDecimal("6.0"), GradeValidator.overall(grade(dims), weights(1, 1, 1, 0, 1, 1)));
    }

    @Test
    void rejectsInvalidWeights() {
        assertThrows(IllegalArgumentException.class, () -> GradeValidator.validateWeights(Map.of("requirements", 1)));
        assertThrows(IllegalArgumentException.class, () -> GradeValidator.validateWeights(weights(6, 1, 1, 1, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> GradeValidator.validateWeights(weights(-1, 1, 1, 1, 1, 1)));
        assertThrows(IllegalArgumentException.class, () -> GradeValidator.validateWeights(weights(0, 0, 0, 0, 0, 0)));
        Map<String, Integer> withNull = weights(1, 1, 1, 1, 1, 1);
        withNull.put("tradeoffs", null);
        assertThrows(IllegalArgumentException.class, () -> GradeValidator.validateWeights(withNull));
    }

    @Test
    void oldRubricJsonWithoutWeightsStillLoadsAndScoresEqually() throws Exception {
        ObjectMapper om = new ObjectMapper();
        Rubric old = om.readValue("{\"mustHave\":[\"a\"],\"tradeoffs\":[],\"redFlags\":[],\"expectations\":\"x\"}",
                Rubric.class);
        assertFalse(old.hasWeights());
        List<DimensionScore> dims = allDimensions(8);
        dims.set(0, new DimensionScore(Dimension.REQUIREMENTS.key(), 9, "ok"));
        assertEquals(new BigDecimal("8.2"), GradeValidator.overall(grade(dims), old.weights()));

        Rubric weighted = om.readValue("{\"mustHave\":[],\"tradeoffs\":[],\"redFlags\":[],\"expectations\":\"x\","
                + "\"weights\":{\"requirements\":3,\"architecture\":1,\"data_model\":5,\"scalability\":1,"
                + "\"tradeoffs\":2,\"reliability_security\":1}}", Rubric.class);
        assertEquals(5, weighted.weights().get("data_model"));
    }
}
