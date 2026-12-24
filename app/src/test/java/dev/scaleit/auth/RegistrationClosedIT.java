package dev.scaleit.auth;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.auth.OAuthAccounts.RefusedException;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.AuthProvider;
import dev.scaleit.repo.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;

@TestPropertySource(properties = "scaleit.auth.registration-open=false")
class RegistrationClosedIT extends IntegrationTestBase {

    @Autowired
    OAuthAccounts accounts;
    @Autowired
    UserRepository users;

    @Test
    void stopsNewAccountsButLetsExistingOnesIn() {
        AppUser existing = users.saveAndFlush(AppUser.fromProvider("ada", "ada@example.com"));
        assertEquals(existing.getId(), accounts.signIn(AuthProvider.GOOGLE, "g-1", "ADA@example.com", "ada").getId());

        RefusedException e = assertThrows(RefusedException.class,
                () -> accounts.signIn(AuthProvider.GOOGLE, "g-9", "new@example.com", "new"));
        assertEquals(OAuthError.REGISTRATION_CLOSED, e.reason());
        assertEquals(1, users.count());
    }
}
