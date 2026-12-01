package dev.scaleit.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** The controlled tag vocabulary (table tag). New tags are added by migration, not by authors. */
@Repository
public class TagRepository {

    public record TagInfo(String slug, String label, long problems) {
    }

    private final JdbcTemplate jdbc;

    public TagRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every tag with its number of published problems, most used first. */
    public List<TagInfo> withCounts() {
        return jdbc.query("""
                SELECT t.slug, t.label, count(p.id) AS problems
                  FROM tag t
                  LEFT JOIN problem_tag pt ON pt.tag = t.slug
                  LEFT JOIN problem p ON p.id = pt.problem_id AND p.status = 'PUBLISHED'
                 GROUP BY t.slug, t.label
                 ORDER BY problems DESC, t.label
                """, (rs, i) -> new TagInfo(rs.getString("slug"), rs.getString("label"), rs.getLong("problems")));
    }

    public Set<String> slugs() {
        return new TreeSet<>(jdbc.queryForList("SELECT slug FROM tag", String.class));
    }

    public Map<String, String> labels() {
        Map<String, String> labels = new LinkedHashMap<>();
        jdbc.query("SELECT slug, label FROM tag ORDER BY label", rs -> {
            labels.put(rs.getString("slug"), rs.getString("label"));
        });
        return labels;
    }
}
