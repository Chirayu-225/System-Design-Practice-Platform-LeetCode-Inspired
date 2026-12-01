package dev.scaleit.grading;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.Improvement;

import java.util.List;

/** Wire shapes returned by the Python grader. Kept separate from the stored domain records. */
public final class GraderResponses {

    private GraderResponses() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Usage(int inputTokens, int outputTokens, int calls) {
        static final Usage NONE = new Usage(0, 0, 0);
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Grade(
            List<GradeResult.DimensionScore> dimensions,
            List<String> strengths,
            List<String> gaps,
            String model,
            String promptVersion,
            Usage usage) {

        public GradeResult toResult() {
            return new GradeResult(dimensions, strengths, gaps, model, promptVersion);
        }

        public Usage usageOrNone() {
            return usage == null ? Usage.NONE : usage;
        }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Improve(String kind, String content, String model, String promptVersion, Usage usage) {

        public Improvement toImprovement() {
            return new Improvement(kind, content);
        }

        public Usage usageOrNone() {
            return usage == null ? Usage.NONE : usage;
        }
    }

    /** /draft-problem: a generated problem, still untrusted until it passes catalog.ProblemValidator. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Draft(String title, String prompt, GradeRequest.WireRubric rubric, List<String> tags,
                        String model, String promptVersion, Usage usage) {
    }

    /** Error body: {"code", "message", "retryable", "retry_after_s"} — see contract/grading-contract.json. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Error(String code, String message, Boolean retryable, Double retryAfterS) {
    }
}
