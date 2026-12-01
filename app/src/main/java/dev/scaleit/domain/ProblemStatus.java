package dev.scaleit.domain;

/** Review lifecycle of a problem. Only PUBLISHED problems are listed, opened or graded. */
public enum ProblemStatus {
    DRAFT("Draft"),
    IN_REVIEW("In review"),
    PUBLISHED("Published"),
    REJECTED("Rejected"),
    ARCHIVED("Archived");

    private final String label;

    ProblemStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
