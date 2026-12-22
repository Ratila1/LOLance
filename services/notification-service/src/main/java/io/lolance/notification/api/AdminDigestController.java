package io.lolance.notification.api;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.digest.DigestEnqueuer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/admin/digest")
@Tag(name = "Admin — Digest")
@SecurityRequirement(name = "adminToken")
public class AdminDigestController {

    private static final Logger log = LoggerFactory.getLogger(AdminDigestController.class);

    private final DigestEnqueuer enqueuer;
    private final NotificationProperties props;

    public AdminDigestController(DigestEnqueuer enqueuer, NotificationProperties props) {
        this.enqueuer = enqueuer;
        this.props = props;
    }

    @PostMapping("/run")
    @Operation(
            summary = "Запустить дневной дайджест вручную",
            description = "Немедленно ставит в очередь RabbitMQ задачи на отправку дневного дайджеста всем активным подписчикам DAILY_DIGEST с привязанным Telegram."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Задачи дайджеста поставлены в очередь",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = DigestRunResponse.class))),
            @ApiResponse(responseCode = "400", description = "Некорректный формат параметра day (ожидается YYYY-MM-DD)",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "401", description = "Отсутствует или невалиден X-Admin-Token",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem"))),
            @ApiResponse(responseCode = "403", description = "Недостаточно прав (требуется роль ADMIN)",
                    content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "#/components/schemas/Problem")))
    })
    public ResponseEntity<DigestRunResponse> runDigest(
            @Parameter(description = "Дата дайджеста в формате YYYY-MM-DD (по умолчанию — текущая дата в зоне дайджеста)", example = "2026-12-17")
            @RequestParam(required = false) String day) {
        String digestDay;
        if (day != null) {
            try {
                digestDay = LocalDate.parse(day).toString();
            } catch (DateTimeParseException ex) {
                throw new ValidationException("day must be in YYYY-MM-DD format");
            }
        } else {
            digestDay = LocalDate.now(props.digest().zone()).toString();
        }
        log.info("event=admin_call action=digest_run path=/admin/digest/run digestDay={}", digestDay);
        int count = enqueuer.enqueueImmediate(digestDay);
        return ResponseEntity.ok(new DigestRunResponse(digestDay, count));
    }

    @Schema(description = "Результат ручного запуска дневного дайджеста")
    public record DigestRunResponse(
            @Schema(description = "Дата дайджеста (YYYY-MM-DD)", example = "2026-12-17")
            String digestDay,
            @Schema(description = "Количество поставленных в очередь уведомлений", example = "0")
            int enqueuedCount
    ) {}
}
