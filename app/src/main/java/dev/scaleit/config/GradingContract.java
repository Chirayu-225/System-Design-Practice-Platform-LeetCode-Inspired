package dev.scaleit.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.grading.GradeValidator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Loads contract/grading-contract.json (the same file the Python grader reads) and refuses to
 * start if the Java enums disagree with it. Drift between the two services becomes a startup
 * error on your machine instead of a confusing failure at grading time.
 */
@Component
public class GradingContract {

    private final int version;

    public GradingContract(ObjectMapper mapper) throws IOException {
        JsonNode root;
        try (InputStream in = new ClassPathResource("contract/grading-contract.json").getInputStream()) {
            root = mapper.readTree(in);
        }
        this.version = root.path("version").asInt();

        Set<String> contractDims = new HashSet<>();
        root.path("dimensions").forEach(d -> contractDims.add(d.path("key").asText()));
        Set<String> javaDims = Arrays.stream(Dimension.values()).map(Dimension::key).collect(Collectors.toSet());
        check(contractDims, javaDims, "dimensions", "domain/Dimension.java");

        Set<String> contractKinds = new HashSet<>();
        root.path("improvementKinds").forEach(k -> contractKinds.add(k.asText()));
        check(contractKinds, GradeValidator.IMPROVEMENT_KINDS, "improvementKinds", "GradeValidator.IMPROVEMENT_KINDS");

        checkWeighting(root.path("weighting"));
    }

    /**
     * The overall-score rule exists twice (here and grader/app/scoring.py). Both run the contract's
     * test vectors, so the two copies can't silently compute different scores.
     */
    static void checkWeighting(JsonNode weighting) {
        if (weighting.path("minWeight").asInt(-1) != GradeValidator.MIN_WEIGHT
                || weighting.path("maxWeight").asInt(-1) != GradeValidator.MAX_WEIGHT) {
            throw new IllegalStateException("grading-contract.json weighting range does not match GradeValidator "
                    + GradeValidator.MIN_WEIGHT + "-" + GradeValidator.MAX_WEIGHT);
        }
        for (JsonNode v : weighting.path("vectors")) {
            BigDecimal expected = new BigDecimal(v.path("overall").asText());
            BigDecimal actual = GradeValidator.overall(vectorGrade(v), vectorWeights(v));
            if (expected.compareTo(actual) != 0) {
                throw new IllegalStateException("weighting vector '" + v.path("name").asText() + "': contract says "
                        + expected + ", GradeValidator.overall gives " + actual);
            }
        }
    }

    static GradeResult vectorGrade(JsonNode v) {
        List<GradeResult.DimensionScore> dims = new ArrayList<>();
        v.path("scores").fields().forEachRemaining(e ->
                dims.add(new GradeResult.DimensionScore(e.getKey(), e.getValue().asInt(), "vector")));
        return new GradeResult(dims, List.of(), List.of(), "contract", "contract");
    }

    static Map<String, Integer> vectorWeights(JsonNode v) {
        JsonNode w = v.path("weights");
        if (w.isNull() || w.isMissingNode()) {
            return null;
        }
        Map<String, Integer> out = new HashMap<>();
        w.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asInt()));
        return out;
    }

    private static void check(Set<String> contract, Set<String> java, String field, String where) {
        if (!contract.equals(java)) {
            throw new IllegalStateException("grading-contract.json " + field + " " + contract
                    + " do not match " + where + " " + java + ". Update one to match the other.");
        }
    }

    public int version() {
        return version;
    }
}
