package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.AuthProvider;
import dev.scaleit.domain.UserIdentity;
import dev.scaleit.repo.UserIdentityRepository;
import dev.scaleit.repo.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Turns a provider account into one of our users: a known identity signs in; otherwise a known verified
 * email gets the identity linked to it; otherwise a new USER account is made. Never touches an admin.
 * Callers must pass only an email the provider has verified (see OAuthUserServices).
 */
@Service
public class OAuthAccounts {

    /** Sign-in refused. The reason is a key into OAuthError. */
    public static class RefusedException extends RuntimeException {
        private final OAuthError reason;

        RefusedException(OAuthError reason) {
            super(reason.code());
            this.reason = reason;
        }

        public OAuthError reason() {
            return reason;
        }
    }

    private static final int MAX_USERNAME = 30;

    private final UserRepository users;
    private final UserIdentityRepository identities;
    private final AuthProperties props;
    private final TransactionTemplate tx;
    /** Names a provider account may not take: the admin's could later be promoted or impersonated. */
    private final Set<String> reserved = new HashSet<>(Set.of("admin", "administrator", "root", DevAuth.DEV_USERNAME));

    public OAuthAccounts(UserRepository users, UserIdentityRepository identities, AuthProperties props,
                         PlatformTransactionManager txManager) {
        this.users = users;
        this.identities = identities;
        this.props = props;
        this.tx = new TransactionTemplate(txManager);
        if (props.adminUsername() != null) {
            reserved.add(props.adminUsername().strip().toLowerCase(Locale.ROOT));
        }
    }

    public AppUser signIn(AuthProvider provider, String subject, String verifiedEmail, String suggestedName) {
        String email = verifiedEmail == null ? "" : verifiedEmail.strip().toLowerCase(Locale.ROOT);
        if (subject == null || subject.isBlank() || email.isEmpty() || email.length() > 254) {
            throw new RefusedException(OAuthError.EMAIL_NOT_VERIFIED);
        }
        try {
            return tx.execute(s -> findOrCreate(provider, subject, email, suggestedName));
        } catch (DataIntegrityViolationException e) {
            // Two first sign-ins at the same moment: the other one won, so this time its rows are found.
            return tx.execute(s -> findOrCreate(provider, subject, email, suggestedName));
        }
    }

    private AppUser findOrCreate(AuthProvider provider, String subject, String email, String suggestedName) {
        Optional<UserIdentity> known = identities.findByProviderAndSubject(provider, subject);
        if (known.isPresent()) {
            return notAdmin(users.findById(known.get().getUserId()).orElseThrow());
        }
        AppUser user = users.findByEmail(email).map(OAuthAccounts::notAdmin).orElse(null);
        if (user == null) {
            if (!props.registrationOpen()) {
                throw new RefusedException(OAuthError.REGISTRATION_CLOSED);
            }
            user = users.saveAndFlush(AppUser.fromProvider(freeUsername(suggestedName), email));
        }
        identities.saveAndFlush(new UserIdentity(user.getId(), provider, subject));
        return user;
    }

    private static AppUser notAdmin(AppUser user) {
        if (user.isAdmin()) {
            throw new RefusedException(OAuthError.NOT_ALLOWED);
        }
        return user;
    }

    private String freeUsername(String suggested) {
        String base = usernameBase(suggested);
        if (isFree(base)) {
            return base;
        }
        for (int i = 2; i < 20; i++) {
            if (isFree(base + "-" + i)) {
                return base + "-" + i;
            }
        }
        return base.substring(0, Math.min(base.length(), 17)) + "-" + UUID.randomUUID().toString().substring(0, 12);
    }

    private boolean isFree(String name) {
        return !reserved.contains(name.toLowerCase(Locale.ROOT)) && users.findByUsername(name).isEmpty();
    }

    /** Always matches UserService.USERNAME, with room left for a "-12" suffix. */
    static String usernameBase(String suggested) {
        String s = suggested == null ? "" : suggested.replaceAll("[^A-Za-z0-9_.-]+", "-").replaceAll("^[-.]+", "");
        s = s.substring(0, Math.min(s.length(), MAX_USERNAME - 3)).replaceAll("[-.]+$", "");
        return s.length() < 3 ? "user" : s;
    }
}
