package dev.scaleit.config;

import dev.scaleit.domain.Problem;
import dev.scaleit.grading.GradeValidator;
import dev.scaleit.repo.ProblemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Startup check on every problem's dimension weights.
 * Invalid weights stop the app (a config bug that would break grading later, at the worst time).
 * Missing weights only warn: the problem still works, its overall score is just an equal-weight mean,
 * which is the mistake V4 fixed, so someone adding a problem should notice.
 */
@Component
public class RubricWeightsCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RubricWeightsCheck.class);

    private final ProblemRepository problems;

    public RubricWeightsCheck(ProblemRepository problems) {
        this.problems = problems;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> unweighted = new ArrayList<>();
        for (Problem p : problems.findAll()) {
            if (!p.getRubric().hasWeights()) {
                if (!p.isArchived()) {
                    unweighted.add(p.getSlug());
                }
                continue;
            }
            try {
                GradeValidator.validateWeights(p.getRubric().weights());
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Problem '" + p.getSlug() + "' has invalid rubric weights: "
                        + e.getMessage(), e);
            }
        }
        if (!unweighted.isEmpty()) {
            log.warn("Problems without dimension weights (scored as an equal-weight mean): {}", unweighted);
        }
    }
}
