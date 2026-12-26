package dev.scaleit.web;

import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.RequireUser;
import dev.scaleit.auth.Sessions;
import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemStatus;
import dev.scaleit.grading.GradingService;
import dev.scaleit.grading.GradingService.DailyLimitException;
import dev.scaleit.grading.GradingService.IdempotencyConflictException;
import dev.scaleit.grading.GradingService.OverloadedException;
import dev.scaleit.grading.GradingService.UserDailyLimitException;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.DimensionScoreRepository;
import dev.scaleit.repo.ProblemRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.UUID;

/** Attempts are private: only their owner (or an admin) can see them. Everything here needs a signed-in user. */
@Controller
@RequireUser
public class AttemptController {

    static final int MIN_ANSWER_CHARS = 80;
    static final int MAX_ANSWER_CHARS = 12_000;

    private final ProblemRepository problems;
    private final AttemptRepository attempts;
    private final DimensionScoreRepository dimensionScores;
    private final GradingService gradingService;
    private final SubmissionRateLimiter rateLimiter;

    public AttemptController(ProblemRepository problems, AttemptRepository attempts,
                             DimensionScoreRepository dimensionScores, GradingService gradingService,
                             SubmissionRateLimiter rateLimiter) {
        this.problems = problems;
        this.attempts = attempts;
        this.dimensionScores = dimensionScores;
        this.gradingService = gradingService;
        this.rateLimiter = rateLimiter;
    }

    /**
     * HTMX form post. Returns the result fragment (which polls itself while PENDING) plus a fresh
     * idempotency key for the form, swapped in out-of-band. The key is what makes a double click
     * or a retried POST return the same attempt instead of creating, and paying for, a second one.
     */
    @PostMapping("/problems/{slug}/attempts")
    public String submit(@PathVariable String slug,
                         @RequestParam(defaultValue = "") String answer,
                         @RequestParam(required = false) UUID idempotencyKey,
                         Model model,
                         HttpServletRequest request,
                         HttpServletResponse response) {
        long userId = user(request).id();
        Problem problem = problems.findBySlugAndStatus(slug, ProblemStatus.PUBLISHED)
                .orElseThrow(() -> new NotFoundException("No problem " + slug));

        String trimmed = answer.strip();
        if (trimmed.length() < MIN_ANSWER_CHARS || trimmed.length() > MAX_ANSWER_CHARS) {
            return error(model, "Your answer must be between %d and %d characters (currently %d)."
                    .formatted(MIN_ANSWER_CHARS, MAX_ANSWER_CHARS, trimmed.length()));
        }
        if (idempotencyKey == null) {
            // Without a key a retried POST would be graded (and paid for) twice. The form always sends one.
            return error(model, "This form is out of date. Refresh the page and submit again.");
        }

        Attempt attempt;
        try {
            // A replay of an accepted request skips the rate limit: it creates nothing new.
            attempt = gradingService.findExisting(idempotencyKey, trimmed, userId).orElse(null);
            if (attempt == null) {
                if (!rateLimiter.tryAcquire("user:" + userId)) {
                    return error(model, "You're submitting faster than the AI free tiers allow. Wait a minute and try again.");
                }
                attempt = submitOrReplay(problem, trimmed, idempotencyKey, userId);
            }
        } catch (IdempotencyConflictException e) {
            return error(model, "This form was already submitted with a different answer. Refresh the page to start a new attempt.");
        } catch (UserDailyLimitException e) {
            return error(model, "You have used your %d reviews for today. You can submit again after 00:00 UTC; until then your text stays saved as a draft in this browser."
                    .formatted(e.limit()));
        } catch (DailyLimitException e) {
            return error(model, "Today's free grading limit for this site has been reached. Please come back tomorrow (it resets at 00:00 UTC).");
        } catch (OverloadedException e) {
            return error(model, "The grading queue is full right now. Please try again in a few minutes.");
        }

        model.addAttribute("attempt", attempt);
        model.addAttribute("nextIdempotencyKey", UUID.randomUUID());
        // Let the browser URL point at the attempt so a refresh doesn't lose it.
        response.setHeader("HX-Push-Url", "/attempts/" + attempt.getId());
        return "attempts/fragments :: submitted";
    }

    /** Two identical requests racing: the loser hits the unique constraint and returns the winner's attempt. */
    private Attempt submitOrReplay(Problem problem, String answer, UUID key, long userId) {
        try {
            return gradingService.submit(problem, answer, key, userId);
        } catch (DataIntegrityViolationException e) {
            return gradingService.findExisting(key, answer, userId).orElseThrow(() -> e);
        }
    }

    private static String error(Model model, String message) {
        model.addAttribute("error", message);
        return "attempts/fragments :: validation-error";
    }

    /** Polled by the PENDING fragment every 2s. */
    @GetMapping("/attempts/{id}/result")
    @Transactional(readOnly = true)
    public String result(@PathVariable Long id, Model model, HttpServletRequest request) {
        model.addAttribute("attempt", loadOwn(id, request));
        return "attempts/fragments :: result";
    }

    /** Polled by the improvement section while the IMPROVE job is still running. */
    @GetMapping("/attempts/{id}/improvement")
    @Transactional(readOnly = true)
    public String improvement(@PathVariable Long id, Model model, HttpServletRequest request) {
        model.addAttribute("attempt", loadOwn(id, request));
        return "attempts/fragments :: improvement";
    }

    @GetMapping("/attempts/{id}")
    @Transactional(readOnly = true)
    public String detail(@PathVariable Long id, Model model, HttpServletRequest request) {
        model.addAttribute("attempt", loadOwn(id, request));
        return "attempts/detail";
    }

    @GetMapping("/attempts")
    @Transactional(readOnly = true)
    public String history(Model model, HttpServletRequest request) {
        long userId = user(request).id();
        List<Attempt> recent = attempts.findTop50ByUserIdOrderByCreatedAtDesc(userId);
        model.addAttribute("attempts", recent);
        model.addAttribute("dimensionStats", dimensionScores.weakestFirst(userId));
        return "attempts/history";
    }

    /**
     * Someone else's attempt is a 404, not a 403: sequential ids must not reveal which attempts exist.
     * Admins can open any attempt (support and moderation).
     */
    private Attempt loadOwn(Long id, HttpServletRequest request) {
        CurrentUser user = user(request);
        Attempt attempt = attempts.findWithProblemById(id)
                .orElseThrow(() -> new NotFoundException("No attempt " + id));
        if (!attempt.isOwnedBy(user.id()) && !user.isAdmin()) {
            throw new NotFoundException("No attempt " + id);
        }
        return attempt;
    }

    /** @RequireUser on the class guarantees a user; this only unwraps it. */
    private static CurrentUser user(HttpServletRequest request) {
        return Sessions.current(request).orElseThrow(() -> new IllegalStateException("AuthInterceptor let a guest through"));
    }
}
