package dev.scaleit.domain;

/** Lifecycle of the improvement step, which runs as its own job after the score is saved. */
public enum ImprovementStatus {
    PENDING,
    DONE,
    FAILED
}
