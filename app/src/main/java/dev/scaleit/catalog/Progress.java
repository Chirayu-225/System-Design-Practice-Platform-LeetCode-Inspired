package dev.scaleit.catalog;

import java.math.BigDecimal;

/** A learner's status on one problem, LeetCode style. */
public enum Progress {
    NEW("Not started"),
    ATTEMPTED("Attempted"),
    SOLVED("Solved");

    /** Best graded score at or above this counts as solved. */
    public static final BigDecimal SOLVED_AT = new BigDecimal("7.0");

    private final String label;

    Progress(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    static Progress of(long attempts, BigDecimal best) {
        if (best != null && best.compareTo(SOLVED_AT) >= 0) {
            return SOLVED;
        }
        return attempts > 0 ? ATTEMPTED : NEW;
    }
}
