package dev.scaleit.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import dev.scaleit.IntegrationTestBase;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import dev.scaleit.repo.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The whole browser round trip through the real security filters, against a local server that plays Google
 * (with a properly signed ID token) and GitHub. The requests arrive as plain http, as they do behind Render.
 */
@AutoConfigureMockMvc
class OAuthSignInIT extends IntegrationTestBase {

    private static final String SITE = "https://scaleit.example";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static RSAKey key;
    private static HttpServer provider;

    // What the fake provider answers next.
    private static volatile Map<String, Object> googleClaims;
    private static volatile Map<String, Object> githubUser;
    private static volatile Object githubEmails;
    private static volatile String nonce;

    @TestBean
    OAuthClients clients;

    @Autowired
    MockMvc mvc;
    @Autowired
    UserRepository users;
    @Autowired
    UserService passwords;

    /** The app's own registrations, with only the provider addresses changed. */
    static OAuthClients clients() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("k1").generate();
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        answer("/google/token", () -> Map.of("access_token", "t", "token_type", "Bearer", "expires_in", 3600,
                "scope", "openid email", "id_token", idToken()));
        answer("/google/keys", () -> new JWKSet(key.toPublicJWK()).toJSONObject());
        answer("/google/userinfo", () -> googleClaims);
        answer("/github/token", () -> Map.of("access_token", "t", "token_type", "bearer", "scope", "user:email"));
        answer("/github/user/emails", () -> githubEmails);
        answer("/github/user", () -> githubUser);
        provider.start();
        String base = "http://127.0.0.1:" + provider.getAddress().getPort();

        OAuthClients real = OAuthClients.from(
                new OAuthProperties("google-id", "google-secret", "github-id", "github-secret", "", SITE), true);
        return new OAuthClients(real.registrations().stream().map(r -> {
            String p = base + "/" + r.getRegistrationId();
            var b = ClientRegistration.withClientRegistration(r).tokenUri(p + "/token");
            return r.getRegistrationId().equals("google")
                    ? b.jwkSetUri(p + "/keys").userInfoUri(p + "/userinfo").build()
                    : b.userInfoUri(p + "/user").build();
        }).toList());
    }

    private interface Body {
        Object get() throws Exception;
    }

    private static void answer(String path, Body body) {
        provider.createContext(path, exchange -> {
            byte[] bytes;
            int status = 200;
            try {
                bytes = JSON.writeValueAsBytes(body.get());
            } catch (Exception e) {
                status = 500;
                bytes = e.toString().getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    private static String idToken() throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com").audience("google-id")
                .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("nonce", nonce);
        googleClaims.forEach(claims::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), claims.build());
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @AfterAll
    static void stop() {
        provider.stop(0);
    }

    @BeforeEach
    void profiles() {
        google("g-1", "ada@example.com", true);
        github(77, "ada-l", List.of(email("ada@example.com", true, true)));
    }

    private static void google(String sub, String email, Object verified) {
        googleClaims = Map.of("sub", sub, "email", email, "email_verified", verified);
    }

    private static void github(int id, String login, Object emails) {
        // The public profile email is not proof of anything and must be ignored.
        githubUser = Map.of("id", id, "login", login, "email", "public-profile@example.com");
        githubEmails = emails;
    }

    private static Map<String, Object> email(String address, boolean primary, boolean verified) {
        return Map.of("email", address, "primary", primary, "verified", verified);
    }

    private record Result(String location, CurrentUser user) {
    }

    /** Opens the login page, clicks the button, and comes back from the provider in the same browser session. */
    private Result signIn(String registration, String next) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/login").param("next", next).session(session));
        String toProvider = mvc.perform(get("/oauth2/authorization/" + registration).session(session))
                .andReturn().getResponse().getRedirectedUrl();
        assertNotNull(toProvider);
        Map<String, String> q = UriComponentsBuilder.fromUriString(toProvider).build().getQueryParams().toSingleValueMap();
        assertEquals(SITE + "/login/oauth2/code/" + registration, decode(q.get("redirect_uri")), "https, although the request is http");
        nonce = q.containsKey("nonce") ? decode(q.get("nonce")) : null;

        MvcResult back = mvc.perform(get("/login/oauth2/code/" + registration).session(session)
                .param("code", "c").param("state", decode(q.get("state")))).andReturn();
        return new Result(back.getResponse().getRedirectedUrl(), Sessions.current(back.getRequest()).orElse(null));
    }

    private Result signIn(String registration) throws Exception {
        return signIn(registration, "/problems");
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private long identities() {
        return jdbc.queryForObject("SELECT count(*) FROM user_identity", Long.class);
    }

    private void assertRefused(Result r, String code) {
        assertEquals("/login?error=" + code, r.location());
        assertNull(r.user(), "not signed in");
    }

    // ------------------------------------------------------------------ verified and unverified email

    @Test
    void aVerifiedGoogleAccountGetsAUserAccountAndReturnsToThePage() throws Exception {
        Result r = signIn("google", "/problems/" + LIBRARY);

        assertEquals("/problems/" + LIBRARY, r.location());
        assertEquals("ada", r.user().username());
        assertEquals(Role.USER, r.user().role());
        AppUser saved = users.findById(r.user().id()).orElseThrow();
        assertEquals("ada@example.com", saved.getEmail());
        assertNull(saved.getPasswordHash());
        assertEquals(r.user().id(), signIn("google").user().id(), "the second sign-in finds the same account");
        assertEquals(1, users.count());
    }

    @Test
    void anUnverifiedGoogleEmailIsRefused() throws Exception {
        google("g-1", "ada@example.com", false);
        assertRefused(signIn("google"), "email");
        assertEquals(0, users.count());
    }

    @Test
    void githubNeedsAnEmailThatIsBothPrimaryAndVerified() throws Exception {
        github(77, "ada-l", List.of(email("ada@example.com", true, false), email("other@example.com", false, true)));
        assertRefused(signIn("github"), "email");
        github(77, "ada-l", List.of());
        assertRefused(signIn("github"), "email");
        assertEquals(0, users.count());

        github(77, "ada-l", List.of(email("other@example.com", false, true), email("ada@example.com", true, true)));
        Result r = signIn("github");
        assertEquals("ada-l", r.user().username());
        assertEquals("ada@example.com", users.findById(r.user().id()).orElseThrow().getEmail());
    }

    // ------------------------------------------------------------------ linking

    @Test
    void theSameVerifiedEmailIsOneAccountWhateverItsCase() throws Exception {
        long viaGoogle = signIn("google").user().id();
        github(77, "ada-l", List.of(email("Ada@Example.COM", true, true)));

        assertEquals(viaGoogle, signIn("github").user().id());
        assertEquals(1, users.count());
        assertEquals(2, identities());

        // A linked account is recognised by its permanent id, even after its email changes.
        github(77, "renamed", List.of(email("new@example.com", true, true)));
        assertEquals(viaGoogle, signIn("github").user().id());
    }

    @Test
    void anotherEmailIsAnotherAccountWithItsOwnUsername() throws Exception {
        signIn("google");
        google("g-2", "ada@other.example", true);
        assertEquals("ada-2", signIn("google").user().username());
        google("g-3", "admin@example.com", true);
        assertEquals("admin-2", signIn("google").user().username(), "reserved name");
    }

    // ------------------------------------------------------------------ admins

    @Test
    void aProviderAccountNeverReachesAnAdmin() throws Exception {
        AppUser admin = passwords.register("ada", "a-long-password", Role.ADMIN);

        Result r = signIn("google"); // same name as the admin
        assertNotEquals(admin.getId(), r.user().id());
        assertEquals(Role.USER, r.user().role());
        assertEquals("ada-2", r.user().username());
        mvc.perform(get("/admin/problems").sessionAttr(Sessions.USER_ATTR, r.user()))
                .andExpect(result -> assertEquals(404, result.getResponse().getStatus()));

        // The database refuses the states that could connect the two.
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE app_user SET email = 'x@example.com' WHERE id = ?", admin.getId()));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE app_user SET role = 'ADMIN' WHERE id = ?", r.user().id()));
        assertThrows(IllegalStateException.class, () -> users.findById(r.user().id()).orElseThrow().promoteToAdmin());
    }

    @Test
    void anIdentityThatSomehowPointsAtAnAdminIsRefused() throws Exception {
        AppUser admin = passwords.register("boss", "a-long-password", Role.ADMIN);
        jdbc.update("INSERT INTO user_identity (user_id, provider, subject) VALUES (?, 'GOOGLE', 'g-1')", admin.getId());
        assertRefused(signIn("google"), "not-allowed");
    }

    @Test
    void theAdminPageAcceptsOnlyAdminPasswords() throws Exception {
        passwords.register("boss", "a-long-password", Role.ADMIN);
        passwords.register("olduser", "a-long-password", Role.USER); // made by the old password sign-up

        MockHttpServletResponse ok = adminLogin("boss", "a-long-password");
        assertEquals("/admin/problems", ok.getRedirectedUrl());
        assertEquals(401, adminLogin("olduser", "a-long-password").getStatus());
        assertEquals(401, adminLogin("boss", "wrong-password").getStatus());
        assertEquals("/admin/login?next=/admin/import",
                mvc.perform(get("/admin/import")).andReturn().getResponse().getRedirectedUrl());
    }

    private MockHttpServletResponse adminLogin(String name, String password) throws Exception {
        return mvc.perform(post("/admin/login").sessionAttr(CsrfTokens.SESSION_ATTR, "csrf").param("_csrf", "csrf")
                .param("username", name).param("password", password)).andReturn().getResponse();
    }

    // ------------------------------------------------------------------ handshake safety

    @Test
    void aCallbackThatThisBrowserDidNotStartIsRefused() throws Exception {
        MvcResult r = mvc.perform(get("/login/oauth2/code/github").param("code", "c").param("state", "forged")).andReturn();
        assertEquals("/login?error=failed", r.getResponse().getRedirectedUrl());
        assertTrue(Sessions.current(r.getRequest()).isEmpty());
        assertEquals(403, mvc.perform(post("/logout")).andReturn().getResponse().getStatus(), "our CSRF check still runs");
    }
}
