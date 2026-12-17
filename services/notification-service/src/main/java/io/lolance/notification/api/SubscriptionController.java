package io.lolance.notification.api;

import io.lolance.notification.api.dto.CreateSubscriptionRequest;
import io.lolance.notification.api.dto.SubscriptionResponse;
import io.lolance.notification.api.dto.TelegramLinkResponse;
import io.lolance.notification.api.dto.TelegramStatusResponse;
import io.lolance.notification.matching.SubscriptionService;
import io.lolance.security.PlayerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/subscriptions")
@Tag(name = "Subscriptions")
@SecurityRequirement(name = "apiKeyAuth")
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    public SubscriptionController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @PostMapping
    @Operation(
            summary = "Создать подписку",
            description = "Создаёт новую активную подписку для текущего игрока. Дубликаты и превышение лимита в 100 активных подписок возвращают 409."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Подписка создана",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = SubscriptionResponse.class))),
            @ApiResponse(responseCode = "400", description = "Ошибка валидации параметров подписки",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "409", description = "Дубликат подписки или превышен лимит активных подписок",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<SubscriptionResponse> create(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal,
            @Valid @RequestBody CreateSubscriptionRequest request) {
        var response = subscriptionService.create(principal.playerId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    @Operation(
            summary = "Список подписок игрока",
            description = "Возвращает все подписки текущего игрока, отсортированные по дате создания (сначала новые)."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Список подписок",
                    content = @Content(mediaType = "application/json",
                            array = @ArraySchema(schema = @Schema(implementation = SubscriptionResponse.class)))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public List<SubscriptionResponse> getAll(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getAll(principal.playerId());
    }

    @DeleteMapping("/{subscriptionId}")
    @Operation(
            summary = "Удалить подписку",
            description = "Удаляет подписку по идентификатору, если она принадлежит текущему игроку."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Подписка удалена"),
            @ApiResponse(responseCode = "400", description = "Невалидный UUID подписки",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "404", description = "Подписка не найдена",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<Void> delete(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal,
            @Parameter(description = "UUID подписки", example = "57f8ae94-8dea-48fb-b7c8-63628be52979")
            @PathVariable UUID subscriptionId) {
        subscriptionService.delete(principal.playerId(), subscriptionId);
        return ResponseEntity.noContent().build();
    }
}

@RestController
@RequestMapping("/api/telegram")
@Tag(name = "Telegram")
@SecurityRequirement(name = "apiKeyAuth")
class TelegramController {

    private final SubscriptionService subscriptionService;

    TelegramController(SubscriptionService subscriptionService) {
        this.subscriptionService = subscriptionService;
    }

    @GetMapping("/link")
    @Operation(
            summary = "Получить код привязки Telegram",
            description = "Если Telegram ещё не привязан, выпускает одноразовый код на 10 минут; если уже привязан, возвращает code=null."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Информация для привязки Telegram",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = TelegramLinkResponse.class))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public TelegramLinkResponse getLink(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getTelegramLink(principal.playerId());
    }

    @PostMapping("/link")
    @Operation(
            summary = "Сгенерировать новый код привязки Telegram",
            description = "Удаляет предыдущие коды игрока и выпускает новый одноразовый код привязки на 10 минут."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Код привязки сгенерирован",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = TelegramLinkResponse.class))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<TelegramLinkResponse> generateLink(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(subscriptionService.generateLinkCode(principal.playerId()));
    }

    @GetMapping("/status")
    @Operation(
            summary = "Проверить статус привязки Telegram",
            description = "Возвращает флаг привязки и маскированный chatId привязанного Telegram-чата."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Статус привязки Telegram",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = TelegramStatusResponse.class))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public TelegramStatusResponse status(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal) {
        return subscriptionService.getTelegramStatus(principal.playerId());
    }

    @DeleteMapping("/link")
    @Operation(
            summary = "Отвязать Telegram-чат",
            description = "Удаляет привязку Telegram-чата для текущего игрока."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Telegram-чат отвязан"),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-API-Key",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<Void> unlink(
            @Parameter(hidden = true) @AuthenticationPrincipal PlayerPrincipal principal) {
        subscriptionService.unlinkTelegram(principal.playerId());
        return ResponseEntity.noContent().build();
    }
}
