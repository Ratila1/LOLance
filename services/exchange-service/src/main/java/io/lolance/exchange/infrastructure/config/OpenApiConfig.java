package io.lolance.exchange.infrastructure.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * OpenAPI document served at /v3/api-docs (UI at /swagger-ui.html).
 * Security schemes mirror contracts/openapi/exchange.yaml.
 */
@Configuration
@SecurityScheme(name = "apiKeyAuth", type = SecuritySchemeType.APIKEY, in = SecuritySchemeIn.HEADER,
        paramName = "X-API-Key", description = "Player API key (hashed at rest)")
@SecurityScheme(name = "internalToken", type = SecuritySchemeType.APIKEY, in = SecuritySchemeIn.HEADER,
        paramName = "X-Internal-Token", description = "Service-to-service token for /internal/**")
@SecurityScheme(name = "adminToken", type = SecuritySchemeType.APIKEY, in = SecuritySchemeIn.HEADER,
        paramName = "X-Admin-Token", description = "Admin token for /admin/**")
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class OpenApiConfig {

    @Bean
    public OpenAPI exchangeOpenApi(@Value("${server.port:8081}") int serverPort) {
        return new OpenAPI()
                .info(new Info()
                        .title("LOLance Exchange Service API")
                        .version("0.1.0")
                        .description("Exchange trading/auth/admin API for LOLance. Errors use application/problem+json."))
                .servers(List.of(new Server().url("http://localhost:" + serverPort).description("Local")));
    }

    @Bean
    public OpenApiCustomizer exchangeContractCustomizer() {
        return openApi -> {
            openApi.getPaths().values().forEach(path ->
                    path.readOperations().forEach(operation -> operation.setSecurity(List.of())));

            protect(openApi, "/api/orders", "POST", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/orders", "GET", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/orders/{orderId}", "GET", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/orders/{orderId}", "DELETE", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/portfolio", "GET", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/trades", "GET", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/me", "GET", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/api/me/api-key/rotate", "POST", "bearerAuth", "apiKeyAuth");
            protect(openApi, "/admin/players", "POST", "adminToken");
            protect(openApi, "/admin/players/{playerId}/rotate-key", "POST", "adminToken");
            protect(openApi, "/admin/instruments", "POST", "adminToken");
            protect(openApi, "/internal/reconcile/portfolios", "GET", "internalToken");

            addErrorResponses(openApi, "/api/auth/register", "POST", "400");
            addErrorResponses(openApi, "/api/auth/login", "POST", "400", "401");
            addErrorResponses(openApi, "/api/auth/confirm", "POST", "400");
            addErrorResponses(openApi, "/api/instruments/{ticker}", "GET", "404");
            addErrorResponses(openApi, "/api/orderbook/{ticker}", "GET", "404");
            addErrorResponses(openApi, "/api/trades", "GET", "401", "403");
            addErrorResponses(openApi, "/api/orders", "POST", "400", "401", "403", "404", "409", "422", "429");
            addErrorResponses(openApi, "/api/orders", "GET", "401", "403");
            addErrorResponses(openApi, "/api/orders/{orderId}", "GET", "401", "403", "404");
            addErrorResponses(openApi, "/api/orders/{orderId}", "DELETE", "401", "403", "404", "409");
            addErrorResponses(openApi, "/api/portfolio", "GET", "401", "403");
            addErrorResponses(openApi, "/api/me", "GET", "401", "403");
            addErrorResponses(openApi, "/api/me/api-key/rotate", "POST", "401", "403");
            addErrorResponses(openApi, "/admin/players", "POST", "401", "403");
            addErrorResponses(openApi, "/admin/players/{playerId}/rotate-key", "POST", "401", "403", "404");
            addErrorResponses(openApi, "/admin/instruments", "POST", "400", "401", "403");
            addErrorResponses(openApi, "/internal/reconcile/portfolios", "GET", "401", "403");

            addOrderPlacementResponses(openApi);
            addProblemComponents(openApi);
        };
    }

    private static void protect(OpenAPI openApi, String path, String method, String... schemes) {
        var operation = requireOperation(openApi, path, method);
        operation.setSecurity(List.of(schemes).stream()
                .map(scheme -> new SecurityRequirement().addList(scheme))
                .toList());
    }

    private static void addErrorResponses(OpenAPI openApi, String path, String method, String... statusCodes) {
        var operation = requireOperation(openApi, path, method);
        for (String statusCode : statusCodes) {
            String responseName = statusCode.equals("429") ? "RateLimited" : "Problem";
            operation.getResponses().putIfAbsent(statusCode,
                    new ApiResponse().$ref("#/components/responses/" + responseName));
        }
    }

    private static void addOrderPlacementResponses(OpenAPI openApi) {
        var responses = requireOperation(openApi, "/api/orders", "POST").getResponses();
        Content orderContent = new Content().addMediaType("application/json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/Order")));
        responses.put("201", new ApiResponse().description("Created").content(orderContent));

        ApiResponse replayed = responses.get("200");
        replayed.setDescription("Replayed (same Idempotency-Key and same body)");
        replayed.setHeaders(Map.of("Idempotent-Replayed",
                new Header().schema(new BooleanSchema()._enum(List.of(true)))));
    }

    private static io.swagger.v3.oas.models.Operation requireOperation(
            OpenAPI openApi, String path, String method) {
        var pathItem = openApi.getPaths().get(path);
        var operation = pathItem == null ? null : pathItem.readOperationsMap().entrySet().stream()
                .filter(entry -> entry.getKey().name().equalsIgnoreCase(method))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
        if (operation == null) {
            throw new IllegalStateException("OpenAPI operation is missing: " + method + " " + path);
        }
        return operation;
    }

    private static void addProblemComponents(OpenAPI openApi) {
        Components components = openApi.getComponents();
        components.addSchemas("Problem", new ObjectSchema()
                .addProperty("type", new StringSchema())
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema())
                .addProperty("instance", new StringSchema())
                .addProperty("code", new StringSchema())
                .addProperty("traceId", new StringSchema()));

        Schema<?> problemSchema = new Schema<>().$ref("#/components/schemas/Problem");
        Content problemContent = new Content().addMediaType("application/problem+json",
                new MediaType().schema(problemSchema));
        components.addResponses("Problem", new ApiResponse()
                .description("Error (RFC 9457 problem+json)")
                .content(problemContent));

        components.addResponses("RateLimited", new ApiResponse()
                .description("Rate limited")
                .headers(Map.of(
                        "Retry-After", new Header().schema(new IntegerSchema().minimum(BigDecimal.ONE)),
                        "X-RateLimit-Limit", new Header().schema(new IntegerSchema()),
                        "X-RateLimit-Remaining", new Header().schema(new IntegerSchema())))
                .content(problemContent));
    }
}
