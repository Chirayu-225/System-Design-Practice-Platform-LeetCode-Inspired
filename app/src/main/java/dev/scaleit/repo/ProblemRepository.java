package dev.scaleit.repo;

import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Board listing and search live in catalog.ProblemCatalog; this is for loading and saving problems. */
public interface ProblemRepository extends JpaRepository<Problem, Long> {

    Optional<Problem> findBySlug(String slug);

    /** Learners can only open and answer published problems. */
    Optional<Problem> findBySlugAndStatus(String slug, ProblemStatus status);

    boolean existsBySlug(String slug);

    long countByStatus(ProblemStatus status);

    /** Admin review queue, oldest change first (first in, first reviewed). */
    List<Problem> findTop200ByStatusInOrderByUpdatedAtAsc(Collection<ProblemStatus> statuses);

    /** A user's own submissions, newest first. */
    List<Problem> findTop50ByCreatedByOrderByCreatedAtDesc(Long createdBy);

    long countByCreatedByAndStatusIn(Long createdBy, Collection<ProblemStatus> statuses);

    /** Existing titles, so the AI generator can be told not to repeat them. */
    @Query("select p.title from Problem p where p.category = :category and p.status <> dev.scaleit.domain.ProblemStatus.REJECTED order by p.createdAt desc limit 60")
    List<String> recentTitles(dev.scaleit.domain.Category category);
}
