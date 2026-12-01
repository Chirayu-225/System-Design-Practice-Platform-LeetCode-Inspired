package dev.scaleit.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/**
 * A design problem. State changes only through the methods below, which check the lifecycle:
 *
 *   DRAFT --submitForReview--> IN_REVIEW --publish--> PUBLISHED --archive--> ARCHIVED
 *   DRAFT / IN_REVIEW --reject--> REJECTED;  REJECTED --reopen--> DRAFT
 *
 * Content is editable until the problem is published. After that it is frozen: attempts snapshot
 * the rubric anyway, but the prompt they answered must not change under them.
 */
@Entity
@Table(name = "problem")
public class Problem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Level level;

    @Column(nullable = false, columnDefinition = "text")
    private String prompt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Rubric rubric;

    /** Small (at most a handful per problem), so loaded with the problem; templates render it after the transaction. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "problem_tag", joinColumns = @JoinColumn(name = "problem_id"))
    @Column(name = "tag", nullable = false)
    private Set<String> tags = new TreeSet<>();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProblemStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProblemSource source;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "dry_run", columnDefinition = "jsonb")
    private DryRun dryRun;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    /** Soft delete: archived problems leave the board but their attempts (and history) stay. */
    @Column(name = "archived_at")
    private Instant archivedAt;

    protected Problem() {
        // for JPA
    }

    /** A new problem always starts unpublished; see ProblemReviewService for the publishing gate. */
    public Problem(String slug, ProblemContent content, ProblemSource source, Long createdBy, ProblemStatus initial) {
        if (initial != ProblemStatus.DRAFT && initial != ProblemStatus.IN_REVIEW) {
            throw new IllegalArgumentException("A new problem starts as DRAFT or IN_REVIEW, not " + initial);
        }
        this.slug = slug;
        this.source = source;
        this.createdBy = createdBy;
        this.status = initial;
        this.updatedAt = Instant.now();
        apply(content);
    }

    // ------------------------------------------------------------------ lifecycle

    public void updateContent(ProblemContent content) {
        requireEditable();
        apply(content);
        this.dryRun = null; // the old dry run graded a different rubric
        touch();
    }

    public void recordDryRun(DryRun result) {
        requireEditable();
        this.dryRun = result;
        touch();
    }

    public void submitForReview() {
        require(ProblemStatus.DRAFT);
        this.status = ProblemStatus.IN_REVIEW;
        touch();
    }

    /** Callers must run the validation gate first (ProblemReviewService.publish). */
    public void publish() {
        requireEditable();
        this.status = ProblemStatus.PUBLISHED;
        this.reviewNote = null;
        this.publishedAt = Instant.now();
        touch();
    }

    public void reject(String note) {
        requireEditable();
        this.status = ProblemStatus.REJECTED;
        this.reviewNote = note == null || note.isBlank() ? null : note.strip().substring(0, Math.min(note.strip().length(), 500));
        touch();
    }

    public void reopen() {
        require(ProblemStatus.REJECTED);
        this.status = ProblemStatus.DRAFT;
        touch();
    }

    public void archive() {
        require(ProblemStatus.PUBLISHED);
        this.status = ProblemStatus.ARCHIVED;
        this.archivedAt = Instant.now();
        touch();
    }

    public boolean isEditable() {
        return status == ProblemStatus.DRAFT || status == ProblemStatus.IN_REVIEW;
    }

    private void apply(ProblemContent c) {
        this.title = c.title();
        this.category = c.category();
        this.level = c.level();
        this.prompt = c.prompt();
        this.rubric = c.rubric();
        setTags(c.tags());
    }

    private void setTags(Collection<String> newTags) {
        this.tags.clear();
        if (newTags != null) {
            this.tags.addAll(newTags);
        }
    }

    private void requireEditable() {
        if (!isEditable()) {
            throw new IllegalStateException("Problem " + slug + " is " + status + " and can no longer be edited");
        }
    }

    private void require(ProblemStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Problem " + slug + " is " + status + ", expected " + expected);
        }
    }

    private void touch() {
        this.updatedAt = Instant.now();
    }

    // ------------------------------------------------------------------ accessors

    public ProblemContent content() {
        return new ProblemContent(title, category, level, prompt, rubric, tags);
    }

    public Long getId() { return id; }
    public String getSlug() { return slug; }
    public String getTitle() { return title; }
    public Category getCategory() { return category; }
    public Level getLevel() { return level; }
    public String getPrompt() { return prompt; }
    public Rubric getRubric() { return rubric; }
    public Set<String> getTags() { return tags; }
    public ProblemStatus getStatus() { return status; }
    public ProblemSource getSource() { return source; }
    public Long getCreatedBy() { return createdBy; }
    public String getReviewNote() { return reviewNote; }
    public DryRun getDryRun() { return dryRun; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getArchivedAt() { return archivedAt; }
    public boolean isArchived() { return status == ProblemStatus.ARCHIVED; }
    public boolean isPublished() { return status == ProblemStatus.PUBLISHED; }
}
