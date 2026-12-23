package dev.scaleit.web;

import dev.scaleit.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Sign-in throttling as deployed: keyed by the proxy's header, not by anything the client can make up. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "scaleit.proxy.client-ip-header=CF-Connecting-IP")
class ClientIpThrottleIT extends IntegrationTestBase {

    private static final int PER_ADDRESS_LIMIT = 30;

    @Autowired
    MockMvc mvc;

    private MockHttpSession session;
    private String csrf;
    private int attempt;

    /** A failed sign-in with a new username each time, so only the per-address limit can trigger. */
    private int signIn(String clientIp, String forwardedFor) throws Exception {
        return mvc.perform(post("/admin/login").session(session)
                        .param("_csrf", csrf)
                        .param("username", "nobody" + (attempt++))
                        .param("password", "wrong-password-123")
                        .header("CF-Connecting-IP", clientIp)
                        .header("X-Forwarded-For", forwardedFor))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void aSpoofedForwardedForDoesNotBypassTheLimitAndOtherClientsAreUnaffected() throws Exception {
        session = new MockHttpSession();
        String page = mvc.perform(get("/admin/login").session(session)).andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(page);
        assertTrue(m.find(), "login form has a CSRF token");
        csrf = m.group(1);

        for (int i = 0; i < PER_ADDRESS_LIMIT; i++) {
            assertEquals(401, signIn("203.0.113.7", "10.0.0." + i), "attempt " + i);
        }
        assertEquals(429, signIn("203.0.113.7", "198.51.100.99"), "a new X-Forwarded-For buys nothing");
        assertEquals(401, signIn("203.0.113.8", "203.0.113.7"), "someone else is not locked out");
    }
}
