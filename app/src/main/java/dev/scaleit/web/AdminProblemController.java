package dev.scaleit.web;

import dev.scaleit.auth.RequireAdmin;
import dev.scaleit.auth.Sessions;
import dev.scaleit.catalog.ProblemForm;
import dev.scaleit.catalog.ProblemReviewService;
import dev.scaleit.catalog.ProblemReviewService.ImportReport;
import dev.scaleit.catalog.ProblemReviewService.InvalidProblemException;
import dev.scaleit.catalog.TagRepository;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.DryRun;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemStatus;
import dev.scaleit.grading.GraderException;
import dev.scaleit.repo.ProblemRepository;
import dev.scaleit.repo.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The admin side of the catalogue: review queue, editor, dry run, publishing, JSON import/export
 * and the AI generator. Admin only (and a non-admin gets a 404 for every path here).
 */
@Controller
@RequireAdmin
public class AdminProblemController {

    private static final Logger log = LoggerFactory.getLogger(AdminProblemController.class);

    static final long MAX_IMPORT_BYTES = 2_000_000;

    private final ProblemRepository problems;
    private final UserRepository users;
    private final TagRepository tags;
    private final ProblemReviewService review;

    public AdminProblemController(ProblemRepository problems, UserRepository users, TagRepository tags,
                                  ProblemReviewService review) {
        this.problems = problems;
        this.users = users;
        this.tags = tags;
        this.review = review;
    }

    @GetMapping("/admin")
    public String home() {
        return "redirect:/admin/problems";
    }

    // ------------------------------------------------------------------ queue

    @GetMapping("/admin/problems")
    @Transactional(readOnly = true)
    public String queue(@RequestParam(required = false) ProblemStatus status, Model model) {
        Set<ProblemStatus> shown = status == null ? EnumSet.of(ProblemStatus.DRAFT, ProblemStatus.IN_REVIEW) : EnumSet.of(status);
        model.addAttribute("problems", problems.findTop200ByStatusInOrderByUpdatedAtAsc(shown));
        model.addAttribute("selectedStatus", status);
        model.addAttribute("statuses", ProblemStatus.values());
        model.addAttribute("waiting", problems.countByStatus(ProblemStatus.IN_REVIEW));
        return "admin/queue";
    }

    // ------------------------------------------------------------------ create and edit

    @GetMapping("/admin/problems/new")
    public String newForm(Model model) {
        return editor(model, new ProblemForm(), null, List.of());
    }

    @PostMapping("/admin/problems")
    public String create(@ModelAttribute("form") ProblemForm form, BindingResult binding, Model model,
                         HttpServletRequest request, RedirectAttributes flash) {
        if (binding.hasErrors()) {
            return editor(model, form, null, bindingErrors(binding));
        }
        try {
            Problem p = review.createDraft(form.toContent(), dev.scaleit.domain.ProblemSource.ADMIN,
                    Sessions.currentUserId(request));
            flash.addFlashAttribute("notice", "Draft created. Run a dry run, then publish when it's ready.");
            return "redirect:/admin/problems/" + p.getId();
        } catch (InvalidProblemException e) {
            return editor(model, form, null, e.errors());
        }
    }

    @GetMapping("/admin/problems/{id}")
    @Transactional(readOnly = true)
    public String reviewPage(@PathVariable long id, Model model) {
        Problem p = load(id);
        return editor(model, ProblemForm.of(p.content()), p, List.of());
    }

    @PostMapping("/admin/problems/{id}")
    public String update(@PathVariable long id, @ModelAttribute("form") ProblemForm form, BindingResult binding,
                         Model model, RedirectAttributes flash) {
        if (binding.hasErrors()) {
            return editor(model, form, load(id), bindingErrors(binding));
        }
        try {
            review.update(id, form.toContent());
            flash.addFlashAttribute("notice", "Saved. Editing clears the dry run: run it again before publishing.");
            return "redirect:/admin/problems/" + id;
        } catch (InvalidProblemException e) {
            return editor(model, form, load(id), e.errors());
        }
    }

    private String editor(Model model, ProblemForm form, Problem problem, List<String> errors) {
        model.addAttribute("form", form);
        model.addAttribute("problem", problem);
        // "formErrors", not "errors": "errors" is the flash attribute that action redirects (publish, dry run) set.
        model.addAttribute("formErrors", errors);
        model.addAttribute("categories", Category.values());
        model.addAttribute("levels", Level.values());
        model.addAttribute("dimensions", Dimension.values());
        model.addAttribute("allTags", tags.labels());
        model.addAttribute("author", problem == null || problem.getCreatedBy() == null ? null
                : users.findById(problem.getCreatedBy()).map(AppUser::getUsername).orElse("(deleted user)"));
        return "admin/review";
    }

    // ------------------------------------------------------------------ lifecycle actions

    /** Slow (a real grader call, up to ~90s): a plain form post with a "working" indicator. */
    @PostMapping("/admin/problems/{id}/dry-run")
    public String dryRun(@PathVariable long id, RedirectAttributes flash) {
        try {
            DryRun r = review.dryRun(id);
            if (r.passed()) {
                flash.addFlashAttribute("notice", "Dry run passed: the weak answer scored " + r.weakScore()
                        + " (must be below " + r.passBelow() + ").");
            } else {
                flash.addFlashAttribute("errors", List.of("Dry run failed: the weak answer scored " + r.weakScore()
                        + ", but it must be below " + r.passBelow()
                        + ". The rubric is too vague: make must-haves concrete and add red flags."));
            }
        } catch (GraderException e) {
            flash.addFlashAttribute("errors", List.of(graderError(e)));
        } catch (InvalidProblemException e) {
            flash.addFlashAttribute("errors", e.errors());
        }
        return "redirect:/admin/problems/" + id;
    }

    @PostMapping("/admin/problems/{id}/publish")
    public String publish(@PathVariable long id, RedirectAttributes flash) {
        return act(id, flash, () -> review.publish(id), "Published: it's live on the problem board.");
    }

    @PostMapping("/admin/problems/{id}/submit")
    public String submitForReview(@PathVariable long id, RedirectAttributes flash) {
        return act(id, flash, () -> review.submitForReview(id), "Moved to the review queue.");
    }

    @PostMapping("/admin/problems/{id}/reject")
    public String reject(@PathVariable long id, @RequestParam(defaultValue = "") String note, RedirectAttributes flash) {
        return act(id, flash, () -> review.reject(id, note), "Rejected. The author sees your note.");
    }

    @PostMapping("/admin/problems/{id}/reopen")
    public String reopen(@PathVariable long id, RedirectAttributes flash) {
        return act(id, flash, () -> review.reopen(id), "Reopened as a draft.");
    }

    @PostMapping("/admin/problems/{id}/archive")
    public String archive(@PathVariable long id, RedirectAttributes flash) {
        return act(id, flash, () -> review.archive(id), "Archived: off the board; existing attempts keep it.");
    }

    private String act(long id, RedirectAttributes flash, Runnable action, String done) {
        try {
            action.run();
            flash.addFlashAttribute("notice", done);
        } catch (InvalidProblemException e) {
            flash.addFlashAttribute("errors", e.errors());
        }
        return "redirect:/admin/problems/" + id;
    }

    // ------------------------------------------------------------------ AI generator

    @GetMapping("/admin/generate")
    public String generatePage(Model model) {
        model.addAttribute("categories", Category.values());
        model.addAttribute("levels", Level.values());
        return "admin/generate";
    }

    @PostMapping("/admin/generate")
    public String generate(@RequestParam Category category, @RequestParam Level level,
                           @RequestParam(defaultValue = "") String topic, Model model, RedirectAttributes flash) {
        try {
            Problem p = review.generate(category, level, topic);
            flash.addFlashAttribute("notice", "Generated a draft. Review it, run the dry run, then publish.");
            return "redirect:/admin/problems/" + p.getId();
        } catch (GraderException e) {
            return generateError(model, category, level, topic, graderError(e));
        } catch (InvalidProblemException e) {
            return generateError(model, category, level, topic,
                    "The generated problem didn't pass validation, so it wasn't saved: " + String.join("; ", e.errors()));
        }
    }

    private String generateError(Model model, Category category, Level level, String topic, String error) {
        model.addAttribute("errors", List.of(error));
        model.addAttribute("selectedCategory", category);
        model.addAttribute("selectedLevel", level);
        model.addAttribute("topic", topic);
        return generatePage(model);
    }

    // ------------------------------------------------------------------ import / export

    @GetMapping("/admin/import")
    public String importPage() {
        return "admin/import";
    }

    @PostMapping("/admin/import")
    public String importProblems(@RequestParam(required = false) MultipartFile file,
                                 @RequestParam(defaultValue = "") String json,
                                 Model model, HttpServletRequest request) throws IOException {
        String body = json;
        if (file != null && !file.isEmpty()) {
            if (file.getSize() > MAX_IMPORT_BYTES) {
                model.addAttribute("errors", List.of("File is larger than 2 MB"));
                return "admin/import";
            }
            body = new String(file.getBytes(), StandardCharsets.UTF_8);
        }
        if (body.isBlank()) {
            model.addAttribute("errors", List.of("Paste a JSON array or choose a file"));
            return "admin/import";
        }
        try {
            ImportReport report = review.importJson(body, Sessions.currentUserId(request));
            model.addAttribute("report", report);
        } catch (InvalidProblemException e) {
            model.addAttribute("errors", e.errors());
            model.addAttribute("json", json);
        }
        return "admin/import";
    }

    @GetMapping("/admin/problems/export")
    public ResponseEntity<String> export() {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"scaleit-problems.json\"")
                .body(review.exportPublished());
    }

    // ------------------------------------------------------------------ helpers

    /** The exception's own message can name a provider or an internal URL, so it goes to the log only. */
    private static String graderError(GraderException e) {
        log.warn("Admin grader call failed ({}): {}", e.code(), e.getMessage());
        return e.graderNotAnswering()
                ? "The grader is waking up, which takes about a minute. Nothing was lost: wait a minute, then try again."
                : "Grader error (" + e.code() + "). " + e.userMessage();
    }

    private Problem load(long id) {
        return problems.findById(id).orElseThrow(() -> new NotFoundException("No problem " + id));
    }

    static List<String> bindingErrors(BindingResult binding) {
        return binding.getFieldErrors().stream()
                .map(e -> e.getField() + ": " + (e.isBindingFailure() ? "not a valid value" : e.getDefaultMessage()))
                .toList();
    }
}
