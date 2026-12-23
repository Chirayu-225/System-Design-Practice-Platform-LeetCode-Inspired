package dev.scaleit.auth;

/** Why a Google or GitHub sign-in failed. Only the code travels in the URL; the text is looked up here. */
public enum OAuthError {
    EMAIL_NOT_VERIFIED("email", "That account has no verified primary email address. Verify it with the provider, then try again."),
    REGISTRATION_CLOSED("closed", "New accounts are closed right now."),
    NOT_ALLOWED("not-allowed", "That account can't sign in here."),
    FAILED("failed", "Sign-in didn't finish. Please try again.");

    private final String code;
    private final String message;

    OAuthError(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public String code() { return code; }
    public String message() { return message; }

    /** Unknown codes (a hand-edited URL, a provider's own error) read as FAILED. */
    static OAuthError of(String code) {
        for (OAuthError e : values()) {
            if (e.code.equals(code)) {
                return e;
            }
        }
        return FAILED;
    }
}
