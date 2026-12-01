package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The problem board: published problems, filtered, searched and paged in the database, with the
 * signed-in learner's own progress joined in. One query per page, however big the catalogue gets.
 *
 * Plain SQL rather than JPQL because it needs full-text search (tsvector), a LATERAL join and
 * dynamic filters. Every value is a bind parameter; only fixed SQL fragments are concatenated.
 */
@Repository
public class ProblemCatalog {

    private final JdbcTemplate jdbc;

    public ProblemCatalog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param userId the signed-in learner, or null (then progress is empty and its filter is ignored) */
    public CatalogPage search(ProblemQuery query, Long userId) {
        List<Object> params = new ArrayList<>();
        String from = from(userId, params);
        String where = where(query, userId, params);

        Long total = jdbc.queryForObject("SELECT count(*) " + from + where, Long.class, params.toArray());
        long count = total == null ? 0 : total;

        // Clamp to the last page, so a stale ?page=9 after filtering still shows results.
        int lastPage = (int) Math.max(1, (count + ProblemQuery.PAGE_SIZE - 1) / ProblemQuery.PAGE_SIZE);
        int page = Math.min(query.page(), lastPage);

        List<Object> pageParams = new ArrayList<>(params);
        StringBuilder order = new StringBuilder(" ORDER BY ");
        if (query.q() != null) {
            order.append("ts_rank(p.search, websearch_to_tsquery('english', ?)) DESC, ");
            pageParams.add(query.q());
        }
        order.append("""
                p.category,
                CASE p.level WHEN 'LEARNER' THEN 0 WHEN 'EXPERIENCED' THEN 1 ELSE 2 END,
                p.title, p.id
                LIMIT ? OFFSET ?""");
        pageParams.add(ProblemQuery.PAGE_SIZE);
        pageParams.add((page - 1) * ProblemQuery.PAGE_SIZE);

        String select = """
                SELECT p.id, p.slug, p.title, p.category, p.level,
                       ARRAY(SELECT pt.tag FROM problem_tag pt WHERE pt.problem_id = p.id ORDER BY pt.tag) AS tags,
                       mine.best_score, mine.attempts
                """;
        List<CatalogPage.Row> rows = jdbc.query(select + from + where + order, ROW, pageParams.toArray());
        return new CatalogPage(rows, count, page, ProblemQuery.PAGE_SIZE);
    }

    private static String from(Long userId, List<Object> params) {
        if (userId == null) {
            return " FROM problem p CROSS JOIN LATERAL (SELECT NULL::numeric AS best_score, 0::bigint AS attempts) mine";
        }
        params.add(userId);
        return """
                 FROM problem p
                 CROSS JOIN LATERAL (
                       SELECT max(a.overall_score) FILTER (WHERE a.status = 'GRADED') AS best_score,
                              count(*) AS attempts
                         FROM attempt a
                        WHERE a.problem_id = p.id AND a.user_id = ?) mine
                """;
    }

    private static String where(ProblemQuery q, Long userId, List<Object> params) {
        StringBuilder w = new StringBuilder(" WHERE p.status = 'PUBLISHED'");
        if (q.category() != null) {
            w.append(" AND p.category = ?");
            params.add(q.category().name());
        }
        if (q.level() != null) {
            w.append(" AND p.level = ?");
            params.add(q.level().name());
        }
        if (q.tag() != null) {
            w.append(" AND EXISTS (SELECT 1 FROM problem_tag pt WHERE pt.problem_id = p.id AND pt.tag = ?)");
            params.add(q.tag());
        }
        if (q.q() != null) {
            // Full-text for words ("cache invalidation"), plus a title substring match for partial words ("shorten").
            w.append(" AND (p.search @@ websearch_to_tsquery('english', ?) OR p.title ILIKE ? ESCAPE '\\')");
            params.add(q.q());
            params.add("%" + escapeLike(q.q()) + "%");
        }
        if (q.progress() != null && userId != null) {
            switch (q.progress()) {
                case SOLVED -> {
                    w.append(" AND mine.best_score >= ?");
                    params.add(Progress.SOLVED_AT);
                }
                case ATTEMPTED -> {
                    w.append(" AND mine.attempts > 0 AND coalesce(mine.best_score, 0) < ?");
                    params.add(Progress.SOLVED_AT);
                }
                case NEW -> w.append(" AND mine.attempts = 0");
            }
        }
        return w.toString();
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static final RowMapper<CatalogPage.Row> ROW = (rs, i) -> {
        Array tagArray = rs.getArray("tags");
        List<String> tags = tagArray == null ? List.of() : Arrays.asList((String[]) tagArray.getArray());
        BigDecimal best = rs.getBigDecimal("best_score");
        long attempts = rs.getLong("attempts");
        return new CatalogPage.Row(rs.getLong("id"), rs.getString("slug"), rs.getString("title"),
                Category.valueOf(rs.getString("category")), Level.valueOf(rs.getString("level")),
                tags, best, attempts, Progress.of(attempts, best));
    };
}
