package dev.scaleit.domain;

import jakarta.persistence.*;

import java.time.Instant;

/** A Google or GitHub account that signs in as one of our users. */
@Entity
@Table(name = "user_identity")
public class UserIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AuthProvider provider;

    @Column(nullable = false)
    private String subject;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected UserIdentity() {
        // for JPA
    }

    public UserIdentity(Long userId, AuthProvider provider, String subject) {
        this.userId = userId;
        this.provider = provider;
        this.subject = subject;
        this.createdAt = Instant.now();
    }

    public Long getUserId() { return userId; }
    public AuthProvider getProvider() { return provider; }
    public String getSubject() { return subject; }
}
