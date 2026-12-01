package dev.scaleit.grading;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Wire contract for /draft-problem (mirrors grader/app/schemas.py DraftRequest).
 * allowedTags: the controlled vocabulary, so the model can only pick existing tags.
 * avoidTitles: recent titles in the category, so it doesn't generate the same problem twice.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record DraftProblemRequest(String category, String level, String topic, List<String> allowedTags,
                                  List<String> avoidTitles) {
}
