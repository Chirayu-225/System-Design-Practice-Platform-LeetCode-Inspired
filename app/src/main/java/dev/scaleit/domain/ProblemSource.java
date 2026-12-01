package dev.scaleit.domain;

/** Where a problem came from. AI and USER problems are untrusted authors: they need a passing dry run. */
public enum ProblemSource {
    SEED("Seed"),
    ADMIN("Admin"),
    AI("AI generated"),
    USER("User submitted");

    private final String label;

    ProblemSource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean requiresDryRun() {
        return this == AI || this == USER;
    }
}
