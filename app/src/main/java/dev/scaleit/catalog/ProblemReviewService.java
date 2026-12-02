package dev.scaleit.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.DryRun;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.Level;
import dev.scaleit.domain.Problem;
import dev.scaleit.domain.ProblemContent;
import dev.scaleit.domain.ProblemSource;
import dev.scaleit.domain.ProblemStatus;
import dev.scaleit.domain.Rubric;
import dev.scaleit.grading.DraftProblemRequest;
import dev.scaleit.grading.GradeRequest;
import dev.scaleit.grading.GradeValidator;
import dev.scaleit.grading.GraderClient;
import dev.scaleit.grading.GraderResponses;
import dev.scaleit.repo.ProblemRepository;
import dev.scaleit.web.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Every way a problem enters or moves through the catalogue. All of them go through the same
 * validation gate (ProblemValidator) before anything is saved, and publishing adds one more check:
 * problems written by untrusted authors (AI, users) need a passing dry run.
 *
 * Grader calls (dry run, AI generation) are slow, so they run OUTSIDE any transaction, same rule as
 * the job runner: read, call, then write in a short transaction.
 */
@Service
public class ProblemReviewService {

    private static final Logger log = LoggerFactory.getLogger(ProblemReviewService.class);

    /** The validation gate said no. Carries every reason, for the form to show. */
    public static class InvalidProblemException extends RuntimeException {
        private final List<String> errors;

        public InvalidProblemException(List<String> errors) {
            super(String.join("; ", errors));
            this.errors = List.copyOf(errors);
        }

        public List<String> errors() {
            return errors;
        }
    }

    /**
     * A deliberately weak answer: a vague box diagram with no requirements, numbers, data model or
     * failure handling. Any usable rubric scores it low; one that doesn't is too vague to grade with.
     */
    static final String WEAK_ANSWER = """
            I would build a web server and connect it to a database. Users send requests to the server, \
            the server saves the data in the database and sends back a response. If there is more traffic \
            we can add more servers and maybe a cache. This design is simple and it will scale.""";
    /** The weak answer must score strictly below this for the dry run to pass. */
    static final BigDecimal DRY_RUN_PASS_BELOW = new BigDecimal("4.0");

    /** A user can have this many problems waiting for review at once. */
    static final int MAX_OPEN_SUBMISSIONS = 5;
    static final int MAX_IMPORT_ITEMS = 200;

    private final ProblemRepository problems;
    private final TagRepository tags;
    private final GraderClient grader;
    private final TransactionTemplate tx;
    private final ObjectMapper json;

    public ProblemReviewService(ProblemRepository problems, TagRepository tags, GraderClient grader,
                                PlatformTransactionManager txManager, ObjectMapper json) {
        this.problems = problems;
        this.tags = tags;
        this.grader = grader;
        this.tx = new TransactionTemplate(txManager);
        this.json = json;
    }

    // ------------------------------------------------------------------ creating

    /** Admin form or import: starts as a DRAFT. */
    public Problem createDraft(ProblemContent content, ProblemSource source, Long authorId) {
        return create(null, content, source, authorId, ProblemStatus.DRAFT);
    }

    /** "Submit a problem": goes straight into the review queue, limited per user. */
    public Problem submitByUser(ProblemContent content, long userId) {
        long open = problems.countByCreatedByAndStatusIn(userId, EnumSet.of(ProblemStatus.DRAFT, ProblemStatus.IN_REVIEW));
        if (open >= MAX_OPEN_SUBMISSIONS) {
            throw new InvalidProblemException(List.of("You already have " + open
                    + " problems waiting for review. Wait for those to be reviewed before submitting more."));
        }
        return create(null, content, ProblemSource.USER, userId, ProblemStatus.IN_REVIEW);
    }

    /**
     * Startup seed (see SeedLoader): the problem goes live at once, with source SEED, no author and no dry
     * run, because the files ship with the app and were reviewed in the repository. It still goes through
     * the same validation gate as every other way in. A slug that already exists is left untouched.
     *
     * @return true if the problem was created, false if its slug was already there
     * @throws InvalidProblemException if the item is invalid
     */
    public boolean seed(PortableProblem item) {
        if (item == null) {
            throw new InvalidProblemException(List.of("Empty item"));
        }
        String slug = item.slug() == null ? "" : item.slug().strip();
        if (!Slugs.isValid(slug)) {
            throw new InvalidProblemException(List.of("A seed problem needs a valid slug (now '" + slug + "')"));
        }
        ProblemContent content = item.content();
        requireValid(content);
        Boolean created = tx.execute(status -> {
            if (problems.existsBySlug(slug)) {
                return false;
            }
            Problem p = new Problem(slug, content, ProblemSource.SEED, null, ProblemStatus.DRAFT);
            p.publish();
            try {
                problems.saveAndFlush(p);
            } catch (DataIntegrityViolationException e) {
                status.setRollbackOnly(); // another instance seeded it at the same moment
                return false;
            }
            return true;
        });
        return Boolean.TRUE.equals(created);
    }

    private Problem create(String requestedSlug, ProblemContent content, ProblemSource source, Long authorId,
                           ProblemStatus initial) {
        requireValid(content);
        return tx.execute(status -> {
            String slug = requestedSlug != null ? requestedSlug : uniqueSlug(content.title());
            if (requestedSlug != null && (!Slugs.isValid(slug) || problems.existsBySlug(slug))) {
                throw new InvalidProblemException(List.of("Slug '" + slug + "' is invalid or already taken"));
            }
            try {
                return problems.saveAndFlush(new Problem(slug, content, source, authorId, initial));
            } catch (DataIntegrityViolationException e) {
                // Two authors picked the same title at the same moment.
                throw new InvalidProblemException(List.of("A problem with this slug was just created. Try again."));
            }
        });
    }

    private String uniqueSlug(String title) {
        String base = Slugs.from(title);
        if (!problems.existsBySlug(base)) {
            return base;
        }
        for (int i = 2; i < 100; i++) {
            String candidate = base + "-" + i;
            if (!problems.existsBySlug(candidate)) {
                return candidate;
            }
        }
        return base + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ------------------------------------------------------------------ editing and lifecycle

    public Problem update(long id, ProblemContent content) {
        requireValid(content);
        return inTx(id, p -> p.updateContent(content));
    }

    public Problem submitForReview(long id) {
        return inTx(id, Problem::submitForReview);
    }

    /**
     * The publishing gate: still valid (the tag list may have changed since it was saved), and for
     * AI- or user-written problems a passing dry run against the current rubric.
     */
    public Problem publish(long id) {
        return inTx(id, p -> {
            requireValid(p.content());
            if (p.getSource().requiresDryRun() && (p.getDryRun() == null || !p.getDryRun().passed())) {
                throw new InvalidProblemException(List.of(p.getSource().label()
                        + " problems need a passing dry run before they can be published."));
            }
            p.publish();
        });
    }

    public Problem reject(long id, String note) {
        return inTx(id, p -> p.reject(note));
    }

    public Problem reopen(long id) {
        return inTx(id, Problem::reopen);
    }

    public Problem archive(long id) {
        return inTx(id, Problem::archive);
    }

    private Problem inTx(long id, java.util.function.Consumer<Problem> change) {
        return tx.execute(status -> {
            Problem p = problems.findById(id).orElseThrow(() -> new NotFoundException("No problem " + id));
            try {
                change.accept(p);
            } catch (IllegalStateException e) {
                throw new InvalidProblemException(List.of(e.getMessage()));
            }
            return problems.saveAndFlush(p);
        });
    }

    private void requireValid(ProblemContent content) {
        List<String> errors = ProblemValidator.validate(content, tags.slugs());
        if (!errors.isEmpty()) {
            throw new InvalidProblemException(errors);
        }
    }

    // ------------------------------------------------------------------ dry run

    /** Grades {@link #WEAK_ANSWER} against the problem's current rubric and records the outcome. */
    public DryRun dryRun(long id) {
        Problem problem = tx.execute(s -> problems.findById(id).orElseThrow(() -> new NotFoundException("No problem " + id)));
        if (!problem.isEditable()) {
            throw new InvalidProblemException(List.of("Only drafts and problems in review can be dry-run"));
        }
        GraderResponses.Grade response = grader.grade(GradeRequest.forProblem(problem, WEAK_ANSWER),
                "dryrun-problem-" + id + "-" + System.currentTimeMillis());
        GradeResult grade = response.toResult();
        GradeValidator.validate(grade);
        BigDecimal score = GradeValidator.overall(grade, problem.getRubric().weights());
        DryRun result = new DryRun(score, DRY_RUN_PASS_BELOW, score.compareTo(DRY_RUN_PASS_BELOW) < 0,
                grade.model(), Instant.now());

        tx.executeWithoutResult(s -> {
            Problem fresh = problems.findById(id).orElseThrow();
            // The rubric may have been edited while we waited for the grader; that edit cleared the dry run
            // on purpose, and our result graded the old rubric, so don't record it.
            if (fresh.isEditable() && fresh.getUpdatedAt().equals(problem.getUpdatedAt())) {
                fresh.recordDryRun(result);
                problems.saveAndFlush(fresh);
            }
        });
        log.info("Dry run for problem {}: weak answer scored {} ({})", id, score, result.passed() ? "pass" : "FAIL");
        return result;
    }

    // ------------------------------------------------------------------ AI generation

    /** Asks the grader to write a problem on a topic. The result is validated like any other and saved as a DRAFT. */
    public Problem generate(Category category, Level level, String topic) {
        String t = topic == null ? "" : topic.strip();
        if (t.length() < 3 || t.length() > 200) {
            throw new InvalidProblemException(List.of("Topic must be 3-200 characters"));
        }
        List<String> allowed = new ArrayList<>(tags.slugs());
        List<String> avoid = problems.recentTitles(category);
        GraderResponses.Draft draft = grader.draftProblem(
                new DraftProblemRequest(category.name(), level.name(), t, allowed, avoid),
                "draft-" + UUID.randomUUID());

        GradeRequest.WireRubric r = draft.rubric();
        Rubric rubric = r == null ? null
                : new Rubric(r.mustHave(), r.tradeoffs(), r.redFlags(), r.expectations(), r.weights());
        Set<String> draftTags = new TreeSet<>(draft.tags() == null ? List.of() : draft.tags());
        ProblemContent content = new ProblemContent(draft.title(), category, level, draft.prompt(), rubric, draftTags);
        Problem saved = createDraft(content, ProblemSource.AI, null);
        log.info("Generated problem '{}' with {} (prompt {})", saved.getSlug(), draft.model(), draft.promptVersion());
        return saved;
    }

    // ------------------------------------------------------------------ import / export

    /** One item of the import/export format: the editable content plus an optional slug. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PortableProblem(String slug, String title, Category category, Level level, String prompt,
                                  List<String> tags, Rubric rubric) {

        ProblemContent content() {
            return new ProblemContent(title == null ? null : title.strip(), category, level,
                    prompt == null ? null : prompt.strip(), rubric, new TreeSet<>(tags == null ? List.of() : tags));
        }

        static PortableProblem of(Problem p) {
            return new PortableProblem(p.getSlug(), p.getTitle(), p.getCategory(), p.getLevel(), p.getPrompt(),
                    List.copyOf(p.getTags()), p.getRubric());
        }
    }

    public record ImportReport(List<String> created, List<String> failed) {
    }

    /**
     * Imports a JSON array of problems as DRAFTs. Each item is validated on its own: valid ones are
     * saved, invalid ones are reported with their reasons, and one bad item doesn't block the rest.
     */
    public ImportReport importJson(String body, long adminId) {
        PortableProblem[] items;
        try {
            items = json.readValue(body, PortableProblem[].class);
        } catch (JsonProcessingException e) {
            throw new InvalidProblemException(List.of("Not a JSON array of problems: " + e.getOriginalMessage()));
        }
        if (items.length > MAX_IMPORT_ITEMS) {
            throw new InvalidProblemException(List.of("At most " + MAX_IMPORT_ITEMS + " problems per import"));
        }
        List<String> created = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        Set<String> slugsInFile = new LinkedHashSet<>();
        for (int i = 0; i < items.length; i++) {
            PortableProblem item = items[i];
            String name = "#" + (i + 1) + (item == null || item.title() == null ? "" : " \"" + item.title() + "\"");
            if (item == null) {
                failed.add(name + ": empty item");
                continue;
            }
            String slug = item.slug() == null || item.slug().isBlank() ? null : item.slug().strip();
            if (slug != null && !slugsInFile.add(slug)) {
                failed.add(name + ": slug '" + slug + "' appears twice in this file");
                continue;
            }
            try {
                Problem p = create(slug, item.content(), ProblemSource.ADMIN, adminId, ProblemStatus.DRAFT);
                created.add(p.getSlug());
            } catch (InvalidProblemException e) {
                failed.add(name + ": " + String.join("; ", e.errors()));
            }
        }
        return new ImportReport(created, failed);
    }

    /** Every published problem, in the import format: a backup, or a way to move problems between installs. */
    public String exportPublished() {
        List<PortableProblem> out = tx.execute(s -> problems.findAll().stream()
                .filter(Problem::isPublished)
                .map(PortableProblem::of)
                .toList());
        try {
            return json.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
