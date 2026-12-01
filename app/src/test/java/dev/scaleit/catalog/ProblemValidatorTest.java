package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.ProblemContent;
import dev.scaleit.domain.Rubric;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProblemValidatorTest {

    static final Set<String> TAGS = Set.of("caching", "queues");

    static Map<String, Integer> weights(int w) {
        Map<String, Integer> m = new HashMap<>();
        for (String k : List.of("requirements", "architecture", "data_model", "scalability", "tradeoffs", "reliability_security")) {
            m.put(k, w);
        }
        return m;
    }

    static ProblemContent valid() {
        return new ProblemContent("A real title", Category.SDE, Level.EXPERIENCED, "x".repeat(120),
                new Rubric(List.of("one point", "two point", "three point"), List.of("a vs b"), List.of("no cache"),
                        "Experienced: concrete mechanisms expected.", weights(3)),
                Set.of("caching"));
    }

    @Test
    void acceptsAValidProblem() {
        assertEquals(List.of(), ProblemValidator.validate(valid(), TAGS));
    }

    @Test
    void reportsEveryProblemAtOnce() {
        ProblemContent c = valid();
        ProblemContent bad = new ProblemContent("abc", null, c.level(), "short",
                new Rubric(List.of("only one"), List.of(), c.rubric().redFlags(), "too short", null),
                Set.of("not-a-tag"));
        List<String> errors = ProblemValidator.validate(bad, TAGS);
        String all = String.join("\n", errors);
        for (String expected : new String[]{"Title", "Prompt", "Category", "Unknown tags", "Must-have", "Trade-offs",
                "Level expectations", "weights are required"}) {
            assertTrue(all.contains(expected), "missing error about " + expected + " in:\n" + all);
        }
    }

    @Test
    void rejectsOutOfRangeAndAllZeroWeights() {
        ProblemContent c = valid();
        Map<String, Integer> tooHigh = weights(3);
        tooHigh.put("scalability", 9);
        assertTrue(String.join("", ProblemValidator.validate(withWeights(c, tooHigh), TAGS)).contains("Weights"));
        assertTrue(String.join("", ProblemValidator.validate(withWeights(c, weights(0)), TAGS)).contains("above zero"));
    }

    @Test
    void tagsAreRequiredAndCapped() {
        ProblemContent c = valid();
        ProblemContent none = new ProblemContent(c.title(), c.category(), c.level(), c.prompt(), c.rubric(), Set.of());
        assertTrue(ProblemValidator.validate(none, TAGS).contains("Pick at least one tag"));
    }

    private static ProblemContent withWeights(ProblemContent c, Map<String, Integer> w) {
        Rubric r = c.rubric();
        return new ProblemContent(c.title(), c.category(), c.level(), c.prompt(),
                new Rubric(r.mustHave(), r.tradeoffs(), r.redFlags(), r.expectations(), w), c.tags());
    }
}
