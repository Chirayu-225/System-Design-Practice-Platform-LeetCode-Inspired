package dev.scaleit.grading;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import dev.scaleit.domain.Attempt;

import java.util.List;

/** Wire contract for /improve. Spring's authoritative overall score decides rewrite vs additions. */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ImproveRequest(
        String problemTitle,
        String problemPrompt,
        String level,
        String answer,
        List<String> gaps,
        double overall) {

    public static ImproveRequest of(Attempt attempt) {
        return new ImproveRequest(
                attempt.getProblem().getTitle(),
                attempt.getProblem().getPrompt(),
                attempt.getProblem().getLevel().name(),
                attempt.getAnswer(),
                attempt.getGrade().gaps(),
                attempt.getOverallScore().doubleValue());
    }
}
