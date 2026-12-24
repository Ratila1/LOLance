package io.lolance.notification.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * OpenAPI 3 specification served at /v3/api-docs (Swagger UI at /swagger-ui.html).
 */
@Configuration
@SecurityScheme(
        name = "apiKeyAuth",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-API-Key",
        description = "API-ключ игрока (роль PLAYER или MARKET_MAKER, проверяется через exchange-service)"
)
@SecurityScheme(
        name = "adminToken",
        type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER,
        paramName = "X-Admin-Token",
        description = "Статический токен администратора для эндпоинтов /admin/**"
)
public class OpenApiConfig {

    @Bean
    public OpenAPI notificationOpenApi(@Value("${server.port:8084}") int serverPort) {
        String description = """
                Сервис подписок и доставки торговых/новостных уведомлений LOLance.

                ### Типы подписок
                - `PRICE_ABOVE` / `PRICE_BELOW`: алерт при пересечении цены совершённой сделки заданного порога `thresholdMinor` (> 0). Обязателен `ticker`; поддерживается `oneShot`.
                - `MARKET_PRICE_ABOVE` / `MARKET_PRICE_BELOW`: алерт при пересечении расчётной рыночной цены (`fairPriceMinor`) заданного порога `thresholdMinor` (> 0), работает даже без сделок. Обязателен `ticker`; поддерживается `oneShot`; для многоразовых подписок действует cooldown (по умолчанию `5m`).
                - `MY_TRADES`: уведомление о собственных сделках игрока (опционально с фильтром по `ticker`; `thresholdMinor` запрещён).
                - `NEWS`: уведомление о новостях (`hype-news`), опционально с фильтром по `ticker`; `thresholdMinor` запрещён.
                - `DAILY_DIGEST`: ежедневный дайджест портфеля и топ-движений (`ticker` и `thresholdMinor` запрещены; допускается максимум одна активная подписка на игрока).

                ### Ограничения
                - Максимум 100 активных подписок на игрока; дубликаты активных подписок отклоняются с `409 Conflict`.

                ### Привязка Telegram
                1. Вызовите `POST /api/telegram/link` (или `GET /api/telegram/link`), чтобы получить одноразовый код (действует 10 минут).
                2. Отправьте боту команду `/start <код>`.
                3. Проверьте привязку через `GET /api/telegram/status`.

                ### Администрирование
                - `POST /admin/digest/run` — ручной запуск дневного дайджеста за выбранную дату (`YYYY-MM-DD`).
                - `GET /admin/dlq`, `POST /admin/dlq/replay`, `POST /admin/dlq/{notificationId}/replay` — просмотр и повторная отправка сообщений из Dead Letter Queue.

                ### Формат ошибок
                Все ошибки возвращаются в формате RFC 7807/9457 (`application/problem+json`) с полями `code`, `traceId` и `timestamp`.
                """;

        return new OpenAPI()
                .info(new Info()
                        .title("LOLance Notification Service API")
                        .version("0.1.0")
                        .description(description))
                .servers(List.of(new Server().url("http://localhost:" + serverPort).description("Local")))
                .tags(List.of(
                        new Tag().name("Subscriptions").description("Управление подписками игрока на уведомления"),
                        new Tag().name("Telegram").description("Привязка и статус Telegram-чата игрока"),
                        new Tag().name("Admin — Digest").description("Административный запуск ежедневного дайджеста"),
                        new Tag().name("Admin — DLQ").description("Просмотр и повторная отправка сообщений из DLQ")
                ));
    }

    @Bean
    public OpenApiCustomizer problemComponentsCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null) {
                components = new Components();
                openApi.setComponents(components);
            }

            components.addSchemas("Problem", new ObjectSchema()
                    .description("Ошибка в формате RFC 7807/9457 problem+json")
                    .addProperty("type", new StringSchema())
                    .addProperty("title", new StringSchema())
                    .addProperty("status", new IntegerSchema())
                    .addProperty("detail", new StringSchema())
                    .addProperty("instance", new StringSchema())
                    .addProperty("code", new StringSchema())
                    .addProperty("traceId", new StringSchema())
                    .addProperty("timestamp", new StringSchema()));

            Schema<?> problemSchema = new Schema<>().$ref("#/components/schemas/Problem");
            Content problemContent = new Content().addMediaType("application/problem+json",
                    new MediaType().schema(problemSchema));
            components.addResponses("Problem", new ApiResponse()
                    .description("Error (RFC 7807/9457 problem+json)")
                    .content(problemContent));
        };
    }
}
