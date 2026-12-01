package dev.scaleit.repo;

import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult.DimensionScore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

/** Per-dimension scores in their own table, so "what is my weakest area?" is a plain GROUP BY. */
@Repository
public class DimensionScoreRepository {

    public record DimensionStat(String key, String label, BigDecimal average, long attempts) {
    }

    private final JdbcTemplate jdbc;

    public DimensionScoreRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Joins the caller's transaction, so it commits or rolls back with the grade itself. */
    public void replace(long attemptId, List<DimensionScore> scores) {
        jdbc.update("DELETE FROM attempt_dimension_score WHERE attempt_id = ?", attemptId);
        jdbc.batchUpdate("INSERT INTO attempt_dimension_score (attempt_id, dimension, score) VALUES (?, ?, ?)",
                scores, scores.size(), (ps, s) -> {
                    ps.setLong(1, attemptId);
                    ps.setString(2, s.key());
                    ps.setShort(3, (short) s.score());
                });
    }

    /** One learner's average score per dimension across their graded attempts, weakest first. */
    public List<DimensionStat> weakestFirst(long userId) {
        return jdbc.query("""
                SELECT s.dimension, round(avg(s.score), 1) AS average, count(*) AS attempts
                  FROM attempt_dimension_score s
                  JOIN attempt a ON a.id = s.attempt_id
                 WHERE a.user_id = ?
                 GROUP BY s.dimension
                 ORDER BY average ASC, s.dimension
                """, (rs, i) -> new DimensionStat(rs.getString("dimension"),
                Dimension.labelFor(rs.getString("dimension")), rs.getBigDecimal("average"), rs.getLong("attempts")),
                userId);
    }
}
