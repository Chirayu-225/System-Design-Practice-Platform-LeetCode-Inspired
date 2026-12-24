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
 * (with a properly signed ID token). The requests arrive as plain http, as they do behind Render.
 */
@AutoConfigureMockMvc
class OAuthSignInIT extends IntegrationTestBase {

    private static final String SITE = "https://scaleit.example";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static RSAKey key;
    private static HttpServer provider;

    // What the fake provider answers next.
    private static volatile Map<String, Object> googleClaims;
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
        provider.start();
        String base = "http://127.0.0.1:" + provider.getAddress().getPort();

        OAuthClients real = OAuthClients.from(
                new OAuthProperties("google-id", "google-secret", "", SITE), true);
        return new OAuthClients(real.registrations().stream().map(r -> {
            String p = base + "/" + r.getRegistrationId();
            return ClientRegistration.withClientRegistration(r)
                    .tokenUri(p + "/token").jwkSetUri(p + "/keys").userInfoUri(p + "/userinfo").build();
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
    }

    private static void google(String sub, String email, Object verified) {
        googleClaims = Map.of("sub", sub, "email", email, "email_verified", verified);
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

    // ------------------------------------------------------------------ linking

    @Test
    void theSameVerifiedEmailIsOneAccountWhateverItsCase() throws Exception {
        long first = signIn("google").user().id();
        google("g-other", "Ada@Example.COM", true);

        assertEquals(first, signIn("google").user().id());
        assertEquals(1, users.count());
        assertEquals(2, identities());

        // A known account is recognised by its permanent id, even after its email changes.
        google("g-1", "new@example.com", true);
        assertEquals(first, signIn("google").user().id());
    }

    /** GitHub sign-in was removed; the rows it made stay in the database and must not get in the way. */
    @Test
    void someoneWhoUsedGithubGetsTheSameAccountWithGoogle() throws Exception {
        AppUser old = users.saveAndFlush(AppUser.fromProvider("ada-l", "ada@example.com"));
        jdbc.update("INSERT INTO user_identity (user_id, provider, subject) VALUES (?, 'GITHUB', '77')", old.getId());

        Result r = signIn("google");

        assertEquals(old.getId(), r.user().id());
        assertEquals("ada-l", r.user().username());
        assertEquals(2, identities(), "the old row is kept");
        mvc.perform(get("/oauth2/authorization/github"))
                .andExpect(result -> assertEquals(404, result.getResponse().getStatus()));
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
        MvcResult r = mvc.perform(get("/login/oauth2/code/google").param("code", "c").param("state", "forged")).andReturn();
        assertEquals("/login?error=failed", r.getResponse().getRedirectedUrl());
        assertTrue(Sessions.current(r.getRequest()).isEmpty());
        assertEquals(403, mvc.perform(post("/logout")).andReturn().getResponse().getStatus(), "our CSRF check still runs");
    }
}
