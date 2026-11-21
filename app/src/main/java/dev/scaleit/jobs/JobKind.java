package dev.scaleit.jobs;

public enum JobKind {
    /** Score the answer against the rubric. */
    GRADE,
    /** Write the improved answer. Runs after GRADE succeeds, so a failure here never loses the score. */
    IMPROVE
}
