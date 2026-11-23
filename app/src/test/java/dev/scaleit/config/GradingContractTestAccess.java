package dev.scaleit.config;

import com.fasterxml.jackson.databind.JsonNode;
import dev.scaleit.domain.GradeResult;

import java.util.Map;

/** Lets tests in other packages reuse GradingContract's vector parsing (package-private there). */
public final class GradingContractTestAccess {

    private GradingContractTestAccess() {
    }

    public static GradeResult grade(JsonNode vector) {
        return GradingContract.vectorGrade(vector);
    }

    public static Map<String, Integer> weights(JsonNode vector) {
        return GradingContract.vectorWeights(vector);
    }
}
