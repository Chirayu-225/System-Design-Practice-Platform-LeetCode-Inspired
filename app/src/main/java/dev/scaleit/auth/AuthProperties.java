package dev.scaleit.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * adminUsername/adminPassword: optional bootstrap admin (ADMIN_USERNAME / ADMIN_PASSWORD in .env).
 * Created on startup if missing; an existing account with that name is promoted, its password untouched.
 * registrationOpen=false: Google and GitHub accounts that are already known can sign in, new ones can't.
 * enabled=false (AUTH_ENABLED=false) is a TESTING switch: no login, everyone is the built-in "dev" admin. See DevAuth.
 */
@ConfigurationProperties(prefix = "scaleit.auth")
public record AuthProperties(String adminUsername, String adminPassword, boolean registrationOpen, boolean enabled) {
}
