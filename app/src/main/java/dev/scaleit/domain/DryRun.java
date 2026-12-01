package dev.scaleit.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Outcome of grading a deliberately weak answer against a problem's rubric. A rubric that gives a
 * weak answer a high score is too vague to grade fairly, so it must not be published.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DryRun(BigDecimal weakScore, BigDecimal passBelow, boolean passed, String model, Instant ranAt) {
}
