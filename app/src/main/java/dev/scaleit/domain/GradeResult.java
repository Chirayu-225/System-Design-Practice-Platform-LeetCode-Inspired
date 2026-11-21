package dev.scaleit.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * The validated grade, stored as JSONB on the attempt. Tolerant of unknown fields so rows written
 * by older versions of the app still load after the format evolves.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GradeResult(
        List<DimensionScore> dimensions,
        List<String> strengths,
        List<String> gaps,
        String model,
        String promptVersion) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DimensionScore(String key, int score, String comment) {
    }
}
