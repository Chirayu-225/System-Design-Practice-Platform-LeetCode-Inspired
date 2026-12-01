package dev.scaleit.grading;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.Rubric;

import java.util.List;
import java.util.Map;

/** Wire contract to the Python grader (snake_case JSON). Mirrors grader/app/schemas.py. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record GradeRequest(
        String problemTitle,
        String problemPrompt,
        String category,
        String level,
        WireRubric rubric,
        String answer) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record WireRubric(
            List<String> mustHave,
            List<String> tradeoffs,
            List<String> redFlags,
            String expectations,
            Map<String, Integer> weights) {
    }

    /** Grades an arbitrary answer against a problem's current rubric (the publishing dry run). */
    public static GradeRequest forProblem(Problem problem, String answer) {
        Rubric r = problem.getRubric();
        return new GradeRequest(problem.getTitle(), problem.getPrompt(), problem.getCategory().name(),
                problem.getLevel().name(),
                new WireRubric(r.mustHave(), r.tradeoffs(), r.redFlags(), r.expectations(), r.weights()), answer);
    }

    /** Grades against the rubric snapshot taken at submission, not the problem's current rubric. */
    public static GradeRequest of(Attempt attempt) {
        Problem problem = attempt.getProblem();
        Rubric r = attempt.getRubricSnapshot();
        return new GradeRequest(
                problem.getTitle(),
                problem.getPrompt(),
                problem.getCategory().name(),
                problem.getLevel().name(),
                new WireRubric(r.mustHave(), r.tradeoffs(), r.redFlags(), r.expectations(), r.weights()),
                attempt.getAnswer());
    }
}
