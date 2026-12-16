package io.lolance.notification.api;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AdminApiIT extends AbstractIT {

    @Autowired
    MockMvc mockMvc;

    @Test
    void adminDlqListRequiresAdminRole() throws Exception {
        mockMvc.perform(get("/admin/dlq"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminDlqReplayRequiresAdminRole() throws Exception {
        mockMvc.perform(post("/admin/dlq/replay"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminDigestRunRequiresAdminRole() throws Exception {
        mockMvc.perform(post("/admin/digest/run"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminDlqListAndReplayWithAdminToken() throws Exception {
        mockMvc.perform(get("/admin/dlq")
                        .header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").isNumber())
                .andExpect(jsonPath("$.messages").isArray());

        mockMvc.perform(post("/admin/dlq/replay")
                        .header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayedCount").isNumber());
    }

    @Test
    void adminDigestRunWithAdminToken() throws Exception {
        mockMvc.perform(post("/admin/digest/run")
                        .header("X-Admin-Token", "test-admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.digestDay").isString())
                .andExpect(jsonPath("$.enqueuedCount").isNumber());
    }
}
