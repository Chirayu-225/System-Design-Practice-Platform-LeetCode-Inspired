package dev.scaleit.auth;

import dev.scaleit.domain.AuthProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OAuthClientsTest {

    private static OAuthProperties props(String googleId, String googleSecret, String publicUrl, String renderUrl) {
        return new OAuthProperties(googleId, googleSecret, "gh-id", "gh-secret", publicUrl, renderUrl);
    }

    @Test
    void offersOnlyCompletelyConfiguredProviders() {
        assertEquals(List.of(AuthProvider.GITHUB), OAuthClients.from(props("", "", "", ""), true).providers());
        assertEquals(List.of(AuthProvider.GITHUB), OAuthClients.from(props("id", " ", null, null), true).providers());
        assertEquals(List.of(AuthProvider.GOOGLE, AuthProvider.GITHUB),
                OAuthClients.from(props("id", "secret", "", ""), true).providers());
        assertTrue(OAuthClients.from(props("id", "secret", "", ""), false).providers().isEmpty(), "AUTH_ENABLED=false");
    }

    @Test
    void callbackUsesTheConfiguredAddress() {
        String path = "/login/oauth2/code/{registrationId}";
        assertEquals("https://a.onrender.com" + path, callback("", "https://a.onrender.com/"));
        assertEquals("https://my.site" + path, callback("https://my.site", "https://a.onrender.com"), "PUBLIC_URL wins");
        assertEquals("{baseUrl}" + path, callback("", ""), "localhost: from the request");
    }

    private static String callback(String publicUrl, String renderUrl) {
        return OAuthClients.from(props("", "", publicUrl, renderUrl), true).registrations().get(0).getRedirectUri();
    }

    @Test
    void secretsAreNotPrinted() {
        assertFalse(props("id", "very-secret", "", "").toString().contains("very-secret"));
    }

    @Test
    void usernamesAreAlwaysValid() {
        for (String name : new String[]{null, "", "a", "--", "octocat", "jane.doe+news", "Zoë Ünal", "...x...", "名前",
                "x".repeat(80), "a-".repeat(40)}) {
            String base = OAuthAccounts.usernameBase(name);
            assertTrue(UserService.USERNAME.matcher(base + "-19").matches(), name + " -> " + base);
            assertTrue(UserService.USERNAME.matcher(base).matches(), name + " -> " + base);
        }
        assertEquals("jane.doe-news", OAuthAccounts.usernameBase("jane.doe+news"));
    }
}
