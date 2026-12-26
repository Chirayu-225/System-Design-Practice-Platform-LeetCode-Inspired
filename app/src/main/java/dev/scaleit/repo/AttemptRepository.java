package dev.scaleit.repo;

import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.AttemptStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AttemptRepository extends JpaRepository<Attempt, Long> {

    /** Fetch the problem eagerly: open-in-view is off, so templates can't lazy-load. */
    @EntityGraph(attributePaths = "problem")
    Optional<Attempt> findWithProblemById(Long id);

    @EntityGraph(attributePaths = "problem")
    Optional<Attempt> findByIdempotencyKey(UUID idempotencyKey);

    /** One learner's history. */
    @EntityGraph(attributePaths = "problem")
    List<Attempt> findTop50ByUserIdOrderByCreatedAtDesc(Long userId);

    List<Attempt> findTop10ByProblemIdAndUserIdOrderByCreatedAtDesc(Long problemId, Long userId);

    long countByStatus(AttemptStatus status);

    long countByCreatedAtGreaterThanEqual(Instant since);

    long countByUserIdAndCreatedAtGreaterThanEqual(Long userId, Instant since);

    /** Held until the transaction ends, so two submissions can't both take the day's last slot. */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(727001)", nativeQuery = true)
    int lockDailyQuota();

    /** Attempts made before accounts existed go to the first admin, so nobody loses their history. */
    @Transactional
    @Modifying
    @Query("update Attempt a set a.userId = :userId where a.userId is null")
    int claimUnowned(Long userId);
}
