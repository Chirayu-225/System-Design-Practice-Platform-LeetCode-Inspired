package dev.scaleit.web;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.UserService;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Category;
import dev.scaleit.domain.Role;
import dev.scaleit.grading.GraderException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The app as it starts with no OAuth variables at all (application-it.yml), and the pages around sign-in. */
@AutoConfigureMockMvc
class PagesWithoutOAuthIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;
    @Autowired
    UserService users;
    @MockitoSpyBean
    GraderWaker waker;

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Role role) {
        AppUser u = users.register("someone", "a-long-password", role);
        return request.sessionAttr("scaleit.user", CurrentUser.of(u));
    }

    @Test
    void startsHealthyAndOffersNoProvider() throws Exception {
        mvc.perform(get("/actuator/health/live")).andExpect(status().isOk());
        mvc.perform(get("/login")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/oauth2/authorization"))))
                .andExpect(content().string(containsString("Sign-in isn't available right now")));
        mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isNotFound());
        mvc.perform(get("/register")).andExpect(status().isNotFound());
        mvc.perform(get("/problems")).andExpect(status().isOk())
                .andExpect(content().string(not(containsStringIgnoringCase("create account"))))
                .andExpect(content().string(not(containsString("/register"))));
    }

    @Test
    void privacyPageIsPublicAndLinkedFromTheFooter() throws Exception {
        mvc.perform(get("/privacy")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Last updated:")))
                .andExpect(content().string(containsString("mailto:1dt23cd019@dsatm.edu.in")));
        for (String page : new String[]{"/problems", "/login", "/admin/login", "/submit-problem", "/privacy"}) {
            mvc.perform(get(page)).andExpect(content().string(containsString("href=\"/privacy\">Privacy</a>")));
        }
    }

    @Test
    void visitorsAndUsersAreInvitedToWriteInstead() throws Exception {
        String invitation = "Wanna help by adding more problems? Mail us your CV and portfolio, "
                + "we'd love to connect and discuss.";
        for (var request : new MockHttpServletRequestBuilder[]{get("/submit-problem"), as(get("/submit-problem"), Role.USER)}) {
            mvc.perform(request).andExpect(status().isOk())
                    .andExpect(content().string(containsString(invitation)))
                    .andExpect(content().string(containsString("href=\"mailto:1dt23cd019@dsatm.edu.in\"")))
                    .andExpect(content().string(containsString("href=\"/admin/login\">Admin? Login here")))
                    .andExpect(content().string(not(containsString("Submit for review"))));
        }
    }

    @Test
    void onlyAnAdminCanUseTheSubmitForm() throws Exception {
        mvc.perform(as(post("/submit-problem"), Role.USER).sessionAttr("scaleit.csrf", "t").param("_csrf", "t"))
                .andExpect(status().isNotFound());
        jdbc.update("DELETE FROM app_user");
        mvc.perform(as(get("/submit-problem"), Role.ADMIN)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Submit for review")))
                .andExpect(content().string(not(containsString("mailto:"))));
    }

    @Test
    void aSleepingGraderIsExplainedToTheAdmin() throws Exception {
        when(grader.draftProblem(any(), anyString()))
                .thenThrow(new GraderException("GRADER_HTTP_503", true, "Grader responded 503"))
                .thenThrow(new GraderException("UPSTREAM_UNAVAILABLE", true, "groq returned 503"));
        AppUser admin = users.register("boss", "a-long-password", Role.ADMIN);
        for (String[] expected : new String[][]{{"The grader is waking up", "GRADER_HTTP"}, {"UPSTREAM_UNAVAILABLE", "groq"}}) {
            mvc.perform(post("/admin/generate").sessionAttr("scaleit.user", CurrentUser.of(admin))
                            .sessionAttr("scaleit.csrf", "t").param("_csrf", "t")
                            .param("category", Category.values()[0].name()).param("level", "LEARNER").param("topic", "queues"))
                    .andExpect(content().string(containsString(expected[0])))
                    .andExpect(content().string(not(containsString(expected[1]))));
        }
    }

    @Test
    void openingAPageWakesTheGraderButHealthChecksDoNot() throws Exception {
        doNothing().when(waker).wake();
        for (String path : new String[]{"/actuator/health", "/actuator/health/live", "/css/app.css"}) {
            mvc.perform(get(path).header("Accept", "text/html"));
        }
        verify(waker, never()).wake();
        mvc.perform(get("/problems").header("Accept", "text/html")).andExpect(status().isOk());
        verify(waker, times(1)).wake();
    }
}
