package dev.scaleit.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * kind: FULL_REWRITE (score below threshold), STAFF_ADDITIONS (strong answer,
 * only additions), or NONE (nothing meaningful to add; content is null).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Improvement(String kind, String content) {
}
