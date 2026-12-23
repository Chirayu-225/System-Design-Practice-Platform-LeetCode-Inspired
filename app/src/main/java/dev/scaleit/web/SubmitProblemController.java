package dev.scaleit.web;

import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.RequireAdmin;
import dev.scaleit.auth.Sessions;
import dev.scaleit.catalog.ProblemForm;
import dev.scaleit.catalog.ProblemReviewService;
import dev.scaleit.catalog.ProblemReviewService.InvalidProblemException;
import dev.scaleit.catalog.TagRepository;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.Level;
import dev.scaleit.repo.ProblemRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/**
 * "Submit a problem": an admin gets the form, which feeds the review queue. Everyone else, signed in or not,
 * is invited to write in instead.
 */
@Controller
public class SubmitProblemController {

    private final ProblemRepository problems;
    private final TagRepository tags;
    private final ProblemReviewService review;

    public SubmitProblemController(ProblemRepository problems, TagRepository tags, ProblemReviewService review) {
        this.problems = problems;
        this.tags = tags;
        this.review = review;
    }

    @GetMapping("/submit-problem")
    @Transactional(readOnly = true)
    public String form(Model model, HttpServletRequest request) {
        if (Sessions.current(request).filter(CurrentUser::isAdmin).isEmpty()) {
            return "submit/invite";
        }
        return page(model, new ProblemForm(), List.of(), request);
    }

    @PostMapping("/submit-problem")
    @RequireAdmin
    public String submit(@ModelAttribute("form") ProblemForm form, BindingResult binding, Model model,
                         HttpServletRequest request, RedirectAttributes flash) {
        if (binding.hasErrors()) {
            return page(model, form, AdminProblemController.bindingErrors(binding), request);
        }
        try {
            review.submitByUser(form.toContent(), Sessions.currentUserId(request));
            flash.addFlashAttribute("notice", "Thanks! Your problem is in the review queue. You'll see its status below.");
            return "redirect:/submit-problem";
        } catch (InvalidProblemException e) {
            return page(model, form, e.errors(), request);
        }
    }

    private String page(Model model, ProblemForm form, List<String> errors, HttpServletRequest request) {
        model.addAttribute("form", form);
        model.addAttribute("formErrors", errors);
        model.addAttribute("categories", Category.values());
        model.addAttribute("levels", Level.values());
        model.addAttribute("dimensions", Dimension.values());
        model.addAttribute("allTags", tags.labels());
        model.addAttribute("mine", problems.findTop50ByCreatedByOrderByCreatedAtDesc(Sessions.currentUserId(request)));
        return "submit/form";
    }
}
