package dev.scaleit.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * Stored as JSONB on the problem row, and snapshotted onto every attempt at submission time,
 * so editing a problem's rubric later can't change what an old grade meant.
 *
 * weights (contract v3): dimension key -> integer 0-5, how much that dimension counts toward the overall
 * score. Null on rubrics written before V4, which therefore keep their equal-weight scores.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Rubric(
        List<String> mustHave,
        List<String> tradeoffs,
        List<String> redFlags,
        String expectations,
        Map<String, Integer> weights) {

    public boolean hasWeights() {
        return weights != null;
    }
}
