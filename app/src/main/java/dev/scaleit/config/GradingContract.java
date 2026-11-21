package dev.scaleit.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scaleit.domain.Dimension;
import dev.scaleit.grading.GradeValidator;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashSet;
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
