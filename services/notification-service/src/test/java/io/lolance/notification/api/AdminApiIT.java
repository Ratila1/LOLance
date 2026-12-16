package io.lolance.notification.api;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AdminApiIT extends AbstractIT {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    org.jooq.DSLContext dsl;

    @Test
    void adminDlqListRequiresAdminRole() throws Exception {
        mockMvc.perform(get("/admin/dlq"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminDlqReplayRequiresAdminRole() throws Exception {
        mockMvc.perform(post("/admin/dlq/some-id/replay"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminDigestRunRequiresAdminRole() throws Exception {
        mockMvc.perform(post("/admin/digest/run"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminReconcileRequiresInternalRole() throws Exception {
        mockMvc.perform(get("/admin/reconcile/digest/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    // These tests would need proper admin/internal authentication
    // For now they verify the endpoints are protected
}
