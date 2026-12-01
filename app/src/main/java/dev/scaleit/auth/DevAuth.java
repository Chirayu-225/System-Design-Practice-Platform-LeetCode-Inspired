package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * TESTING ONLY: with AUTH_ENABLED=false there is no login. Every visitor is silently signed in as a
 * built-in admin called "dev", so all pages (including /admin) work without an account.
 * The user is a real row, so attempts and submitted problems still have an owner. Its password is random
 * and never shown, so it can't be used to log in if auth is switched back on.
 * With the default (AUTH_ENABLED=true) this class does nothing.
 */
@Component
public class DevAuth implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevAuth.class);
    static final String DEV_USERNAME = "dev";

    private final AuthProperties props;
    private final UserRepository users;
    private final UserService userService;
    private final AttemptRepository attempts;
    private volatile CurrentUser dev;

    public DevAuth(AuthProperties props, UserRepository users, UserService userService, AttemptRepository attempts) {
        this.props = props;
        this.users = users;
        this.userService = userService;
        this.attempts = attempts;
    }

    public boolean active() {
        return !props.enabled();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!active()) {
            return;
        }
        AppUser user = users.findByUsername(DEV_USERNAME).orElseGet(
                () -> userService.register(DEV_USERNAME, UUID.randomUUID() + "-" + UUID.randomUUID(), Role.ADMIN));
        if (!user.isAdmin()) {
            user.promoteToAdmin();
            users.saveAndFlush(user);
        }
        dev = CurrentUser.of(user);
        int claimed = attempts.claimUnowned(user.getId());
        log.warn("AUTH IS DISABLED (AUTH_ENABLED=false): everyone is the '{}' admin. For testing only; "
                + "do not expose this to a network. Assigned {} old attempts to it.", DEV_USERNAME, claimed);
    }

    /** Puts the dev user on the session unless it is already there. */
    void signInIfNeeded(HttpServletRequest request) {
        if (dev == null) {
            return;
        }
        HttpSession session = request.getSession(true);
        if (session.getAttribute(Sessions.USER_ATTR) == null) {
            session.setAttribute(Sessions.USER_ATTR, dev);
        }
    }
}
