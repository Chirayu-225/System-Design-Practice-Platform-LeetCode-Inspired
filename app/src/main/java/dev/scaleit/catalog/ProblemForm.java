package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.ProblemContent;
import dev.scaleit.domain.Rubric;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The problem editor form (admin editor and "submit a problem"). Lists are one item per line, so
 * authors don't write JSON. Binds by name from the request (Spring data binding on a mutable bean).
 */
public class ProblemForm {

    /** Default weight for a fresh form: every dimension counts the same until the author says otherwise. */
    public static final int DEFAULT_WEIGHT = 3;

    private String title = "";
    private Category category;
    private Level level;
    private String prompt = "";
    private List<String> tags = List.of();
    private String mustHave = "";
    private String tradeoffs = "";
    private String redFlags = "";
    private String expectations = "";
    private Map<String, Integer> weights = defaultWeights();

    public static ProblemForm of(ProblemContent c) {
        ProblemForm f = new ProblemForm();
        f.title = c.title();
        f.category = c.category();
        f.level = c.level();
        f.prompt = c.prompt();
        f.tags = List.copyOf(c.tags());
        Rubric r = c.rubric();
        f.mustHave = lines(r.mustHave());
        f.tradeoffs = lines(r.tradeoffs());
        f.redFlags = lines(r.redFlags());
        f.expectations = r.expectations();
        f.weights = r.weights() == null ? defaultWeights() : new LinkedHashMap<>(r.weights());
        return f;
    }

    public ProblemContent toContent() {
        Map<String, Integer> w = new LinkedHashMap<>();
        for (Dimension d : Dimension.values()) {
            w.put(d.key(), weights == null ? null : weights.get(d.key()));
        }
        Rubric rubric = new Rubric(split(mustHave), split(tradeoffs), split(redFlags), strip(expectations), w);
        Set<String> tagSet = new TreeSet<>(tags == null ? List.of() : tags);
        return new ProblemContent(strip(title), category, level, strip(prompt), rubric, tagSet);
    }

    static List<String> split(String text) {
        if (text == null) {
            return List.of();
        }
        return Arrays.stream(text.split("\\R"))
                .map(s -> s.strip().replaceFirst("^[-*•]\\s*", "")) // tolerate pasted bullet lists
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String lines(List<String> items) {
        return items == null ? "" : String.join("\n", items);
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }

    private static Map<String, Integer> defaultWeights() {
        Map<String, Integer> w = new LinkedHashMap<>();
        for (Dimension d : Dimension.values()) {
            w.put(d.key(), DEFAULT_WEIGHT);
        }
        return w;
    }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Category getCategory() { return category; }
    public void setCategory(Category category) { this.category = category; }
    public Level getLevel() { return level; }
    public void setLevel(Level level) { this.level = level; }
    public String getPrompt() { return prompt; }
    public void setPrompt(String prompt) { this.prompt = prompt; }
    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags == null ? List.of() : tags; }
    public String getMustHave() { return mustHave; }
    public void setMustHave(String mustHave) { this.mustHave = mustHave; }
    public String getTradeoffs() { return tradeoffs; }
    public void setTradeoffs(String tradeoffs) { this.tradeoffs = tradeoffs; }
    public String getRedFlags() { return redFlags; }
    public void setRedFlags(String redFlags) { this.redFlags = redFlags; }
    public String getExpectations() { return expectations; }
    public void setExpectations(String expectations) { this.expectations = expectations; }
    public Map<String, Integer> getWeights() { return weights; }
    public void setWeights(Map<String, Integer> weights) { this.weights = weights; }
}
