package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

/** Reads and writes the signed-in user on the HTTP session. */
public final class Sessions {

    static final String USER_ATTR = "scaleit.user";

    private static final String NEXT_ATTR = "scaleit.next";

    private Sessions() {
    }

    public static Optional<CurrentUser> current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? Optional.empty() : Optional.ofNullable((CurrentUser) session.getAttribute(USER_ATTR));
    }

    public static Long currentUserId(HttpServletRequest request) {
        return current(request).map(CurrentUser::id).orElse(null);
    }

    /**
     * Throws the old session away and starts a new one (new id, new CSRF token), so a session id
     * planted before login (session fixation) is worthless afterwards.
     */
    public static void signIn(HttpServletRequest request, AppUser user) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate();
        }
        HttpSession fresh = request.getSession(true);
        fresh.setAttribute(USER_ATTR, CurrentUser.of(user));
        CsrfTokens.tokenFor(request);
    }

    /** Where to go after a provider sign-in; it leaves the site, so the page can't carry it in a form field. */
    static void rememberNext(HttpServletRequest request, String next) {
        request.getSession(true).setAttribute(NEXT_ATTR, safeNext(next));
    }

    static String takeNext(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        String next = (String) session.getAttribute(NEXT_ATTR);
        session.removeAttribute(NEXT_ATTR);
        return next;
    }

    public static void signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }

    /**
     * Where to go after login. Only paths on this site: "//evil.com" or "https://evil.com" would be an
     * open redirect, so anything that isn't a plain local path falls back to the problem board.
     */
    public static String safeNext(String next) {
        if (next == null || next.isBlank() || !next.startsWith("/") || next.startsWith("//")
                || next.startsWith("/\\") || next.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            return "/problems";
        }
        return next;
    }
}
