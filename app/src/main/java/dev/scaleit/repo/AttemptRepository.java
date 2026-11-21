package dev.scaleit.repo;

import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.AttemptStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttemptRepository extends JpaRepository<Attempt, Long> {

    /** Fetch the problem eagerly: open-in-view is off, so templates can't lazy-load. */
    @EntityGraph(attributePaths = "problem")
    Optional<Attempt> findWithProblemById(Long id);

    @EntityGraph(attributePaths = "problem")
    Optional<Attempt> findByIdempotencyKey(UUID idempotencyKey);

    @EntityGraph(attributePaths = "problem")
    List<Attempt> findTop50ByOrderByCreatedAtDesc();

    List<Attempt> findTop10ByProblemIdOrderByCreatedAtDesc(Long problemId);

    long countByStatus(AttemptStatus status);

    /** [problemId, bestScore] for every problem with at least one graded attempt. */
    @Query("""
            select a.problem.id, max(a.overallScore) from Attempt a
            where a.status = dev.scaleit.domain.AttemptStatus.GRADED
            group by a.problem.id
            """)
    List<Object[]> bestScoresByProblem();
}
