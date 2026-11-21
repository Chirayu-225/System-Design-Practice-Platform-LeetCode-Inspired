package dev.scaleit.repo;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.Problem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ProblemRepository extends JpaRepository<Problem, Long> {

    Optional<Problem> findBySlug(String slug);

    /** Archived problems can still be viewed through old attempts, but not opened or submitted to. */
    Optional<Problem> findBySlugAndArchivedAtIsNull(String slug);

    long countByArchivedAtIsNull();

    /** Null parameters mean "no filter". */
    @Query("""
            select p from Problem p
            where p.archivedAt is null
              and (:category is null or p.category = :category)
              and (:level is null or p.level = :level)
            order by p.category,
                     case p.level
                         when dev.scaleit.domain.Level.LEARNER then 0
                         when dev.scaleit.domain.Level.EXPERIENCED then 1
                         else 2
                     end,
                     p.title
            """)
    List<Problem> search(@Param("category") Category category, @Param("level") Level level);
}
