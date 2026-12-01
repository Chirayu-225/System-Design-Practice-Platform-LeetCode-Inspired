package dev.scaleit.catalog;

import dev.scaleit.domain.ProblemContent;
import dev.scaleit.domain.Rubric;
import dev.scaleit.grading.GradeValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The quality gate every problem passes before it is saved, whatever its source (admin form, JSON
 * import, AI generator, user submission). Nothing invalid is ever stored, so the grader never sees
 * a rubric it can't use and the startup weights check (RubricWeightsCheck) can't be tripped by a draft.
 */
public final class ProblemValidator {

    public static final int MIN_PROMPT = 80;
    public static final int MAX_PROMPT = 8_000;
    public static final int MAX_TAGS = 6;

    private ProblemValidator() {
    }

    /** @return human-readable problems; empty means valid */
    public static List<String> validate(ProblemContent c, Set<String> knownTags) {
        List<String> errors = new ArrayList<>();
        if (c == null) {
            return List.of("Problem is empty");
        }
        length(errors, "Title", c.title(), 5, 200);
        length(errors, "Prompt", c.prompt(), MIN_PROMPT, MAX_PROMPT);
        if (c.category() == null) errors.add("Category is required");
        if (c.level() == null) errors.add("Level is required");

        if (c.tags() == null || c.tags().isEmpty()) {
            errors.add("Pick at least one tag");
        } else {
            if (c.tags().size() > MAX_TAGS) errors.add("At most " + MAX_TAGS + " tags");
            List<String> unknown = c.tags().stream().filter(t -> !knownTags.contains(t)).sorted().toList();
            if (!unknown.isEmpty()) errors.add("Unknown tags " + unknown + " (tags come from the fixed list)");
        }

        Rubric r = c.rubric();
        if (r == null) {
            errors.add("Rubric is required");
            return errors;
        }
        items(errors, "Must-have points", r.mustHave(), 3, 12);
        items(errors, "Trade-offs", r.tradeoffs(), 1, 10);
        items(errors, "Red flags", r.redFlags(), 1, 10);
        length(errors, "Level expectations", r.expectations(), 20, 1_000);
        if (r.weights() == null) {
            errors.add("Dimension weights are required (0-5 for each of the six dimensions)");
        } else {
            try {
                GradeValidator.validateWeights(r.weights());
            } catch (IllegalArgumentException e) {
                errors.add("Weights: " + e.getMessage());
            }
        }
        return errors;
    }

    private static void length(List<String> errors, String field, String value, int min, int max) {
        int n = value == null ? 0 : value.strip().length();
        if (n < min || n > max) {
            errors.add(field + " must be " + min + "-" + max + " characters (now " + n + ")");
        }
    }

    private static void items(List<String> errors, String field, List<String> list, int min, int max) {
        int n = list == null ? 0 : list.size();
        if (n < min || n > max) {
            errors.add(field + ": " + min + "-" + max + " items (now " + n + ")");
            return;
        }
        for (String item : list) {
            int len = item == null ? 0 : item.strip().length();
            if (len < 3 || len > 300) {
                errors.add(field + ": each item must be 3-300 characters");
                return;
            }
        }
    }
}
