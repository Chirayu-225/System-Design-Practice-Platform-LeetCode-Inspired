package dev.scaleit.domain;

public enum Category {
    DBMS("DBMS"),
    SDE("SDE"),
    AI_ENGINEERING("AI Engineering"),
    AI_SECURITY("AI Security");

    private final String label;

    Category(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
