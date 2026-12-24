package dev.scaleit.web;

import dev.scaleit.auth.Sessions;
import dev.scaleit.catalog.CatalogPage;
import dev.scaleit.catalog.ProblemCatalog;
import dev.scaleit.catalog.ProblemQuery;
import dev.scaleit.catalog.Progress;
import dev.scaleit.catalog.TagRepository;
import dev.scaleit.domain.AttemptStatus;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemStatus;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.ProblemRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The public side of the catalogue: anyone can browse and read problems; answering needs an account. */
@Controller
public class ProblemController {

    private final ProblemRepository problems;
    private final ProblemCatalog catalog;
    private final TagRepository tags;
    private final AttemptRepository attempts;

    public ProblemController(ProblemRepository problems, ProblemCatalog catalog, TagRepository tags,
                             AttemptRepository attempts) {
        this.problems = problems;
        this.catalog = catalog;
        this.tags = tags;
        this.attempts = attempts;
    }

    /** Public: Google's sign-in settings link here. Keep the text true to what the code does. */
    @GetMapping("/privacy")
    public String privacy() {
        return "privacy";
    }

    @GetMapping("/")
    public String home() {
        return "redirect:/problems";
    }

    /**
     * Full page on a normal request; only the board (search, filters, rows, pager) when htmx asks.
     * Same URL, same handler, so every filtered view is a shareable link.
     */
    @GetMapping("/problems")
    @Transactional(readOnly = true)
    public String list(@RequestParam(required = false) String category,
                       @RequestParam(required = false) String level,
                       @RequestParam(required = false) String tag,
                       @RequestParam(required = false) String q,
                       @RequestParam(required = false) String progress,
                       @RequestParam(defaultValue = "1") int page,
                       @RequestHeader(value = "HX-Request", required = false) String htmx,
                       Model model, HttpServletRequest request) {
        Long userId = Sessions.currentUserId(request);
        // Old or hand-edited links may carry values that no longer exist: ignore them instead of failing.
        Map<String, String> tagLabels = tags.labels();
        Progress progressFilter = lenient(Progress.class, progress);
        ProblemQuery query = new ProblemQuery(lenient(Category.class, category), lenient(Level.class, level),
                tag != null && tagLabels.containsKey(tag.strip()) ? tag : null, q,
                userId == null ? null : progressFilter, page);
        CatalogPage board = catalog.search(query, userId);

        model.addAttribute("query", query);
        model.addAttribute("board", board);
        model.addAttribute("categories", Category.values());
        model.addAttribute("levels", Level.values());
        model.addAttribute("progressValues", Progress.values());
        model.addAttribute("tags", tags.withCounts().stream().filter(t -> t.problems() > 0).toList());
        model.addAttribute("tagLabels", tagLabels);

        // The board fragment (htmx) skips the hero, so skip its numbers too.
        if (htmx == null) {
            model.addAttribute("gradedCount", attempts.countByStatus(AttemptStatus.GRADED));
            if (userId != null) {
                model.addAttribute("solvedCount",
                        catalog.search(new ProblemQuery(null, null, null, null, Progress.SOLVED, 1), userId).total());
            }
        }
        return htmx != null ? "problems/list :: board" : "problems/list";
    }

    /** The enum constant named by an unknown, blank or differently cased value, or null (no filter). */
    private static <E extends Enum<E>> E lenient(Class<E> type, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (E e : type.getEnumConstants()) {
            if (e.name().equalsIgnoreCase(value.strip())) {
                return e;
            }
        }
        return null;
    }

    @GetMapping("/problems/{slug}")
    @Transactional(readOnly = true)
    public String detail(@PathVariable String slug, Model model, HttpServletRequest request) {
        Problem problem = problems.findBySlugAndStatus(slug, ProblemStatus.PUBLISHED)
                .orElseThrow(() -> new NotFoundException("No problem " + slug));
        Long userId = Sessions.currentUserId(request);
        model.addAttribute("problem", problem);
        model.addAttribute("dimensions", Dimension.values());
        model.addAttribute("tagLabels", tags.labels());
        model.addAttribute("recentAttempts", userId == null ? List.of()
                : attempts.findTop10ByProblemIdAndUserIdOrderByCreatedAtDesc(problem.getId(), userId));
        // One key per rendered form: resubmitting this same form is a replay, not a new attempt.
        model.addAttribute("idempotencyKey", UUID.randomUUID());
        return "problems/detail";
    }
}
