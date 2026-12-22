package dev.scaleit.config;

import dev.scaleit.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** application-it.yml points the grader at a closed port, which is what a sleeping grader looks like. */
@AutoConfigureMockMvc
class HealthIT extends IntegrationTestBase {

    @Autowired
    MockMvc mvc;

    @Test
    void theAppStaysHealthyWhileTheGraderIsUnreachable() throws Exception {
        mvc.perform(get("/actuator/health/live")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.grader").doesNotExist());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.grader.status").value("UNKNOWN"));
    }
}
