package dev.scaleit.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordHasherTest {

    // Few iterations: the algorithm is the same, the test is just fast.
    private final PasswordHasher hasher = new PasswordHasher(1_000);

    @Test
    void matchesOnlyTheRightPassword() {
        String stored = hasher.hash("correct horse battery");
        assertTrue(hasher.matches("correct horse battery", stored));
        assertFalse(hasher.matches("correct horse batterY", stored));
        assertFalse(hasher.matches("", stored));
    }

    @Test
    void samePasswordGetsADifferentSaltEveryTime() {
        assertNotEquals(hasher.hash("same password"), hasher.hash("same password"));
    }

    @Test
    void storesSchemeAndIterationsSoTheyCanChangeLater() {
        String stored = hasher.hash("pw-1234567890");
        assertTrue(stored.startsWith("pbkdf2-sha256$1000$"));
        assertFalse(hasher.needsRehash(stored));
        assertTrue(new PasswordHasher().needsRehash(stored), "production iteration count differs");
        assertTrue(new PasswordHasher(1_000).matches("pw-1234567890", stored), "old hashes still verify");
    }

    @Test
    void malformedHashesNeverMatchAndNeverThrow() {
        for (String bad : new String[]{null, "", "plain", "md5$1$a$b", "pbkdf2-sha256$x$a$b", "pbkdf2-sha256$10$!!$!!"}) {
            assertFalse(hasher.matches("anything", bad), String.valueOf(bad));
        }
    }
}
