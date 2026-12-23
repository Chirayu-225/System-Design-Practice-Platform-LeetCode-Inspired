package dev.scaleit.domain;

/** Where a person can sign in from. registrationId is the last part of the callback URL. */
public enum AuthProvider {
    GOOGLE("google", "Google"),
    GITHUB("github", "GitHub");

    private final String registrationId;
    private final String label;

    AuthProvider(String registrationId, String label) {
        this.registrationId = registrationId;
        this.label = label;
    }

    public String registrationId() { return registrationId; }
    public String label() { return label; }

    public static AuthProvider of(String registrationId) {
        for (AuthProvider p : values()) {
            if (p.registrationId.equals(registrationId)) {
                return p;
            }
        }
        throw new IllegalArgumentException("Unknown sign-in provider " + registrationId);
    }
}
