package io.lolance.notification.api;

import io.lolance.notification.support.AbstractIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OpenApiIT extends AbstractIT {

    @Autowired
    MockMvc mockMvc;

    @Test
    void apiDocsServesValidOpenApiSpec() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi", startsWith("3.")))
                .andExpect(jsonPath("$.info.title").value("LOLance Notification Service API"))
                .andExpect(jsonPath("$.components.securitySchemes.apiKeyAuth.name").value("X-API-Key"))
                .andExpect(jsonPath("$.components.securitySchemes.adminToken.name").value("X-Admin-Token"))
                .andExpect(jsonPath("$.components.schemas.Problem").exists())
                .andExpect(jsonPath("$.paths['/api/subscriptions']").exists())
                .andExpect(jsonPath("$.paths['/api/subscriptions/{subscriptionId}']").exists())
                .andExpect(jsonPath("$.paths['/api/telegram/link']").exists())
                .andExpect(jsonPath("$.paths['/api/telegram/status']").exists())
                .andExpect(jsonPath("$.paths['/admin/digest/run']").exists())
                .andExpect(jsonPath("$.paths['/admin/dlq']").exists())
                .andExpect(jsonPath("$.paths['/admin/dlq/replay']").exists())
                .andExpect(jsonPath("$.paths['/admin/dlq/{notificationId}/replay']").exists())
                .andExpect(jsonPath("$.paths['/api/subscriptions'].get.parameters").doesNotExist());
    }

    @Test
    void swaggerUiRedirects() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
    }
}
