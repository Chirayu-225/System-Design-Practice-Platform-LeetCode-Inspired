package dev.scaleit.domain;

import java.util.Set;

/** The editable part of a problem: what authors write and what the validation gate checks. */
public record ProblemContent(
        String title,
        Category category,
        Level level,
        String prompt,
        Rubric rubric,
        Set<String> tags) {
}
