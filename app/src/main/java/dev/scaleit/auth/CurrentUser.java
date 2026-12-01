package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;

import java.io.Serializable;

/** What the session remembers about the signed-in user. Small and serializable; never the password hash. */
public record CurrentUser(long id, String username, Role role) implements Serializable {

    public static CurrentUser of(AppUser u) {
        return new CurrentUser(u.getId(), u.getUsername(), u.getRole());
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
