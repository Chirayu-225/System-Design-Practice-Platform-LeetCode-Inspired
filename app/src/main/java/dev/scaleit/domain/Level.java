package dev.scaleit.domain;

public enum Level {
    LEARNER("Learner"),
    EXPERIENCED("Experienced"),
    SENIOR("Senior");

    private final String label;

    Level(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
