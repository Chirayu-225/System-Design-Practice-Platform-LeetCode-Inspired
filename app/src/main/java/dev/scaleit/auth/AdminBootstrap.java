package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates (or promotes) the admin named by ADMIN_USERNAME / ADMIN_PASSWORD, then gives that admin
 * every attempt made before accounts existed, so the pre-V6 history isn't orphaned.
 * With no ADMIN_USERNAME set nothing happens, and the admin pages are unreachable.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AuthProperties props;
    private final UserRepository users;
    private final UserService userService;
    private final AttemptRepository attempts;

    public AdminBootstrap(AuthProperties props, UserRepository users, UserService userService, AttemptRepository attempts) {
        this.props = props;
        this.users = users;
        this.userService = userService;
        this.attempts = attempts;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String name = props.adminUsername();
        if (name == null || name.isBlank()) {
            log.info("No ADMIN_USERNAME set: no admin account, so the review queue and problem generator are disabled");
            return;
        }
        AppUser admin = users.findByUsername(name.strip()).orElse(null);
        if (admin == null) {
            if (props.adminPassword() == null || props.adminPassword().isBlank()) {
                throw new IllegalStateException("ADMIN_USERNAME is set but ADMIN_PASSWORD is empty: set a password of "
                        + UserService.MIN_PASSWORD + "+ characters in .env");
            }
            admin = userService.register(name, props.adminPassword(), Role.ADMIN);
            log.info("Created admin account '{}'", admin.getUsername());
        } else if (admin.isProviderAccount()) {
            log.error("ADMIN_USERNAME '{}' belongs to a Google or GitHub account, which can't be an admin. "
                    + "Choose another ADMIN_USERNAME.", admin.getUsername());
            return;
        } else if (!admin.isAdmin()) {
            admin.promoteToAdmin();
            users.saveAndFlush(admin);
            log.info("Promoted '{}' to admin", admin.getUsername());
        }
        int claimed = attempts.claimUnowned(admin.getId());
        if (claimed > 0) {
            log.info("Assigned {} attempts made before accounts existed to admin '{}'", claimed, admin.getUsername());
        }
    }
}
