package dev.scaleit.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "app_user")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String username;

    /** Never the password itself: see auth.PasswordHasher. Null for people who sign in with Google or GitHub. */
    @Column(name = "password_hash", length = 200)
    private String passwordHash;

    /** Verified by the provider, lower case. Always null for admins, so no provider account can reach one. */
    @Column(length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AppUser() {
        // for JPA
    }

    public AppUser(String username, String passwordHash, Role role) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = Instant.now();
    }

    /** A Google or GitHub user: always a USER, never with a password. */
    public static AppUser fromProvider(String username, String verifiedEmail) {
        AppUser u = new AppUser(username, null, Role.USER);
        u.email = verifiedEmail;
        return u;
    }

    /** Signs in with a provider, so must never become an admin. */
    public boolean isProviderAccount() { return email != null || passwordHash == null; }

    public void promoteToAdmin() {
        if (isProviderAccount()) {
            throw new IllegalStateException("A Google or GitHub account can't become an admin");
        }
        this.role = Role.ADMIN;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public String getEmail() { return email; }
    public Role getRole() { return role; }
    public boolean isAdmin() { return role == Role.ADMIN; }
    public Instant getCreatedAt() { return createdAt; }
}
