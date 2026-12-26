package dev.scaleit.web;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.UserService;
import dev.scaleit.domain.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** What every page tells the browser: run only our own script files, use https, keep no copy of a page. */
@AutoConfigureMockMvc
class SecurityHeadersIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    UserService users;

    private MockHttpSession admin() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("scaleit.user", CurrentUser.of(users.register("boss", "a-long-password", Role.ADMIN)));
        return session;
    }

    @Test
    void everyPageHasTheContentSecurityPolicyHstsAndNoStore() throws Exception {
        MockHttpSession session = admin();
        long attempt = newAttempt().getId();
        long problem = problem(LIBRARY).getId();
        for (String page : List.of("/problems", "/problems/" + LIBRARY, "/login", "/admin/login", "/privacy", "/submit-problem",
                "/attempts", "/attempts/" + attempt, "/attempts/" + attempt + "/result", "/admin/problems",
                "/admin/problems/" + problem, "/admin/problems/new", "/admin/import", "/admin/generate", "/no-such-page")) {
            mvc.perform(get(page).session(session))
                    .andExpect(header().string("Content-Security-Policy", allOf(
                            containsString("default-src 'self'"), containsString("script-src 'self';"),
                            containsString("object-src 'none'"), containsString("base-uri 'none'"),
                            containsString("form-action 'self'"), containsString("frame-ancestors 'none'"),
                            containsString("img-src 'self' data:;"))))
                    // Sent although the app itself sees plain http: the hosting proxy ends the TLS connection.
                    .andExpect(header().string("Strict-Transport-Security", "max-age=31536000"))
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        }
    }

    @Test
    void staticFilesStayCacheable() throws Exception {
        for (String file : List.of("/js/app.js", "/css/app.css", "/vendor/htmx.min.js", "/vendor/fonts/fonts.css", "/favicon.svg")) {
            mvc.perform(get(file)).andExpect(status().isOk())
                    .andExpect(header().doesNotExist("Cache-Control"))
                    .andExpect(header().exists("Content-Security-Policy"));
        }
    }

    @Test
    void pagesHaveNoInlineScriptThatThePolicyWouldBlock() throws Exception {
        MockHttpSession session = admin();
        for (String page : List.of("/problems", "/problems/" + LIBRARY, "/login", "/admin/problems/new", "/admin/import")) {
            mvc.perform(get(page).session(session)).andExpect(status().is(anyOf(is(200), is(302))))
                    .andExpect(content().string(not(matchesPattern("(?is).*(<script(?![^>]*\\ssrc=)|\\son[a-z]+\\s*=\\s*[\"']|javascript:).*"))));
        }
    }
}
