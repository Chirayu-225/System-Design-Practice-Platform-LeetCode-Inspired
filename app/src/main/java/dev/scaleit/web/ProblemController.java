package dev.scaleit.web;

import dev.scaleit.domain.AttemptStatus;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.Problem;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.ProblemRepository;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Controller
public class ProblemController {

    private final ProblemRepository problems;
    private final AttemptRepository attempts;

    public ProblemController(ProblemRepository problems, AttemptRepository attempts) {
        this.problems = problems;
        this.attempts = attempts;
    }

    @GetMapping("/")
    public String home() {
        return "redirect:/problems";
    }

    /**
     * Full page on a normal request; only the board (filter chips + rows) when HTMX asks
     * (a filter chip was clicked). Same URL, same handler.
     */
    @GetMapping("/problems")
    @Transactional(readOnly = true)
    public String list(@RequestParam(required = false) Category category,
                       @RequestParam(required = false) Level level,
                       @RequestHeader(value = "HX-Request", required = false) String htmx,
                       Model model) {
        Map<Long, BigDecimal> best = new HashMap<>();
        for (Object[] row : attempts.bestScoresByProblem()) {
            best.put((Long) row[0], (BigDecimal) row[1]);
        }

        model.addAttribute("problems", problems.search(category, level));
        model.addAttribute("bestScores", best);
        model.addAttribute("categories", Category.values());
        model.addAttribute("levels", Level.values());
        model.addAttribute("selectedCategory", category);
        model.addAttribute("selectedLevel", level);
        model.addAttribute("totalProblems", problems.countByArchivedAtIsNull());
        model.addAttribute("gradedCount", attempts.countByStatus(AttemptStatus.GRADED));

        return htmx != null ? "problems/list :: board" : "problems/list";
    }

    @GetMapping("/problems/{slug}")
    @Transactional(readOnly = true)
    public String detail(@PathVariable String slug, Model model) {
        Problem problem = problems.findBySlugAndArchivedAtIsNull(slug)
                .orElseThrow(() -> new NotFoundException("No problem " + slug));
        model.addAttribute("problem", problem);
        model.addAttribute("dimensions", Dimension.values());
        model.addAttribute("recentAttempts", attempts.findTop10ByProblemIdOrderByCreatedAtDesc(problem.getId()));
        // One key per rendered form: resubmitting this same form is a replay, not a new attempt.
        model.addAttribute("idempotencyKey", UUID.randomUUID());
        return "problems/detail";
    }
}
