package dev.scaleit.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Stored as JSONB on the problem row, and snapshotted onto every attempt at submission time,
 * so editing a problem's rubric later can't change what an old grade meant.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Rubric(
        List<String> mustHave,
        List<String> tradeoffs,
        List<String> redFlags,
        String expectations) {
}
