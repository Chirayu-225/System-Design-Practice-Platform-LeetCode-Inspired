package dev.scaleit.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One submission and its grading outcome. State changes only through the mark* methods, which
 * check the current state; @Version makes the database enforce it too: an UPDATE built from a
 * stale read fails instead of overwriting someone else's change.
 *
 *   PENDING --markGraded--> GRADED  (improvementStatus: PENDING --> DONE | FAILED)
 *   PENDING --markFailed--> FAILED
 */
@Entity
@Table(name = "attempt")
public class Attempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Version
    private long version;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    @Column(nullable = false, columnDefinition = "text")
    private String answer;

    /** Owner. Null only for attempts made before accounts existed (V6), until an admin claims them. */
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "idempotency_key", unique = true)
    private UUID idempotencyKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rubric_snapshot", nullable = false, columnDefinition = "jsonb")
    private Rubric rubricSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AttemptStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private GradeResult grade;

    @Column(name = "overall_score", precision = 3, scale = 1)
    private BigDecimal overallScore;

    @Column(name = "grade_model", length = 80)
    private String gradeModel;

    @Column(name = "prompt_version", length = 40)
    private String promptVersion;

    @Column(name = "input_tokens", nullable = false)
    private int inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private int outputTokens;

    @Column(name = "error_code", length = 40)
    private String errorCode;

    /** User-safe text only. Internal details go to the logs, never to the page. */
    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Improvement improvement;

    @Enumerated(EnumType.STRING)
    @Column(name = "improvement_status")
    private ImprovementStatus improvementStatus;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "graded_at")
    private Instant gradedAt;

    protected Attempt() {
        // for JPA
    }

    public Attempt(Problem problem, String answer, UUID idempotencyKey) {
        this(problem, answer, idempotencyKey, null);
    }

    public Attempt(Problem problem, String answer, UUID idempotencyKey, Long userId) {
        this.problem = problem;
        this.userId = userId;
        this.answer = answer;
        this.idempotencyKey = idempotencyKey;
        this.rubricSnapshot = problem.getRubric();
        this.status = AttemptStatus.PENDING;
        this.createdAt = Instant.now();
    }

    public void markGraded(GradeResult grade, BigDecimal overallScore, int inputTokens, int outputTokens) {
        requireStatus(AttemptStatus.PENDING);
        this.grade = grade;
        this.overallScore = overallScore;
        this.gradeModel = grade.model();
        this.promptVersion = grade.promptVersion();
        addUsage(inputTokens, outputTokens);
        this.status = AttemptStatus.GRADED;
        this.gradedAt = Instant.now();
        this.improvementStatus = ImprovementStatus.PENDING;
    }

    public void markFailed(String code, String userMessage) {
        requireStatus(AttemptStatus.PENDING);
        this.status = AttemptStatus.FAILED;
        this.errorCode = code;
        this.errorMessage = truncate(userMessage == null ? "Unknown error" : userMessage, 500);
        this.gradedAt = Instant.now();
    }

    public void markImproved(Improvement improvement, int inputTokens, int outputTokens) {
        requireImprovementPending();
        this.improvement = improvement;
        addUsage(inputTokens, outputTokens);
        this.improvementStatus = ImprovementStatus.DONE;
    }

    public void markImprovementFailed(String code) {
        requireImprovementPending();
        this.improvementStatus = ImprovementStatus.FAILED;
        this.errorCode = code;
    }

    private void requireStatus(AttemptStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Attempt " + id + " is " + status + ", expected " + expected);
        }
    }

    private void requireImprovementPending() {
        requireStatus(AttemptStatus.GRADED);
        if (improvementStatus != ImprovementStatus.PENDING) {
            throw new IllegalStateException("Attempt " + id + " improvement is " + improvementStatus);
        }
    }

    private void addUsage(int in, int out) {
        this.inputTokens += Math.max(in, 0);
        this.outputTokens += Math.max(out, 0);
    }

    private static String truncate(String s, int max) {
        return s.substring(0, Math.min(s.length(), max));
    }

    public boolean isPending() { return status == AttemptStatus.PENDING; }
    public boolean isGraded() { return status == AttemptStatus.GRADED; }
    public boolean isFailed() { return status == AttemptStatus.FAILED; }
    public boolean isImprovementPending() { return improvementStatus == ImprovementStatus.PENDING; }
    public boolean isImprovementFailed() { return improvementStatus == ImprovementStatus.FAILED; }

    public Long getId() { return id; }
    public long getVersion() { return version; }
    public Problem getProblem() { return problem; }
    public String getAnswer() { return answer; }
    public Long getUserId() { return userId; }
    public boolean isOwnedBy(Long user) { return userId != null && userId.equals(user); }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public Rubric getRubricSnapshot() { return rubricSnapshot; }
    public AttemptStatus getStatus() { return status; }
    public GradeResult getGrade() { return grade; }
    public BigDecimal getOverallScore() { return overallScore; }
    public String getGradeModel() { return gradeModel; }
    public String getPromptVersion() { return promptVersion; }
    public int getInputTokens() { return inputTokens; }
    public int getOutputTokens() { return outputTokens; }
    public String getErrorCode() { return errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public Improvement getImprovement() { return improvement; }
    public ImprovementStatus getImprovementStatus() { return improvementStatus; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getGradedAt() { return gradedAt; }
}
