package io.lolance.exchange.api.admin;

import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.ExchangeCoreService;
import io.lolance.exchange.domain.model.Instrument;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/admin/instruments")
public class AdminInstrumentController {
    private final ExchangeCoreService exchangeCoreService;

    public AdminInstrumentController(ExchangeCoreService exchangeCoreService) {
        this.exchangeCoreService = exchangeCoreService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Instrument create(@Valid @RequestBody CreateInstrumentRequest request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Request body is required");
        }
        return exchangeCoreService.registerInstrument(
                request.ticker(),
                request.memeId(),
                request.initialPriceMinor(),
                request.totalShares(),
                request.marketMakerPlayerId()
        );
    }

    public record CreateInstrumentRequest(
            @NotBlank @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]{1,15}$") String ticker,
            @NotNull UUID memeId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            @Min(1) long initialPriceMinor,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            @Min(1) long totalShares,
            @NotNull UUID marketMakerPlayerId
    ) {}
}
