package dev.scaleit.domain;

import java.util.Arrays;
import java.util.Optional;

/** The fixed scoring dimensions. Must match grader/app/schemas.py. */
public enum Dimension {
    REQUIREMENTS("requirements", "Requirements & scoping"),
    ARCHITECTURE("architecture", "High-level architecture"),
    DATA_MODEL("data_model", "Data model & storage"),
    SCALABILITY("scalability", "Scalability & bottlenecks"),
    TRADEOFFS("tradeoffs", "Trade-offs & justification"),
    RELIABILITY_SECURITY("reliability_security", "Failure modes, reliability & security");

    private final String key;
    private final String label;

    Dimension(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public static Optional<Dimension> fromKey(String key) {
        return Arrays.stream(values()).filter(d -> d.key.equals(key)).findFirst();
    }

    public static String labelFor(String key) {
        return fromKey(key).map(Dimension::label).orElse(key);
    }
}
