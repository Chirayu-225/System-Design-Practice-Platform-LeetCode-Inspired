package dev.scaleit.web;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.UserService;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** One account must not use up the day's gradings for everybody. */
@AutoConfigureMockMvc
@TestPropertySource(properties = {"scaleit.submissions.daily-limit=5", "scaleit.submissions.per-user-daily=2",
        "grader.poll-initial-delay=PT1H"})
class PerUserDailyLimitIT extends IntegrationTestBase {

    private static final String ACCEPTED = "hx-get=\"/attempts/";

    @Autowired
    MockMvc mvc;
    @Autowired
    UserService users;

    private void submit(AppUser user, UUID key, String expected) throws Exception {
        mvc.perform(post("/problems/" + LIBRARY + "/attempts").sessionAttr("scaleit.user", CurrentUser.of(user))
                        .sessionAttr("scaleit.csrf", "t").param("_csrf", "t")
                        .param("answer", ANSWER).param("idempotencyKey", key.toString()))
                .andExpect(content().string(containsString(expected)));
    }

    @Test
    void aUserWhoReachesTheLimitWaitsWhileOthersCanStillSubmit() throws Exception {
        AppUser anna = users.register("anna", "a-long-password", Role.USER);
        AppUser ben = users.register("ben", "a-long-password", Role.USER);
        UUID first = UUID.randomUUID();
        submit(anna, first, ACCEPTED);
        submit(anna, UUID.randomUUID(), ACCEPTED);
        submit(anna, UUID.randomUUID(), "used your 2 reviews for today");
        submit(anna, first, ACCEPTED); // a replay costs nothing
        submit(ben, UUID.randomUUID(), ACCEPTED);
        assertEquals(3, attempts.count());

        jdbc.update("UPDATE attempt SET created_at = created_at - interval '1 day'");
        submit(anna, UUID.randomUUID(), ACCEPTED); // a new day
    }

    @Test
    void theSharedLimitStillHolds() throws Exception {
        for (String name : new String[]{"anna", "ben"}) {
            AppUser user = users.register(name, "a-long-password", Role.USER);
            submit(user, UUID.randomUUID(), ACCEPTED);
            submit(user, UUID.randomUUID(), ACCEPTED);
        }
        submit(users.register("cleo", "a-long-password", Role.USER), UUID.randomUUID(), ACCEPTED);
        submit(users.register("dora", "a-long-password", Role.USER), UUID.randomUUID(), "limit for this site has been reached");
    }

    @Test
    void peopleReadWhoGetsTheirAnswerBeforeTheySubmit() throws Exception {
        AppUser anna = users.register("anna", "a-long-password", Role.USER);
        mvc.perform(get("/problems/" + LIBRARY).sessionAttr("scaleit.user", CurrentUser.of(anna)))
                .andExpect(content().string(stringContainsInOrder("sent to outside AI services", "personal", "Submit for review")));
        mvc.perform(get("/privacy")).andExpect(content().string(allOf(containsString("Google (Gemini)"), containsString("Groq"),
                containsString("human reviewers may read it"), containsString("up to 30 days"))));
    }
}
