package io.lolance.crowdsimulator.api;

import io.lolance.crowdsimulator.simulation.CrowdSimulation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin")
class CrowdAdminController {
    private final CrowdSimulation simulation;

    CrowdAdminController(CrowdSimulation simulation) {
        this.simulation = simulation;
    }

    /** Applies a timed boost to an active meme and returns 404 if the meme is unavailable. */
    @PostMapping("/viral/{ticker}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void boost(@PathVariable @Pattern(regexp = "[A-Z0-9][A-Z0-9-]{1,15}") String ticker,
               @RequestParam(defaultValue = "30") @Min(1) @Max(100) int multiplier,
               @RequestParam(defaultValue = "60") @Min(1) @Max(3600) int durationSec) {
        if (!simulation.boost(ticker, multiplier, durationSec)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Inactive ticker");
        }
    }

    /** Replaces the settings used by the next simulation tick. */
    @PostMapping("/config")
    CrowdSimulation.Settings configure(@Valid @RequestBody CrowdSimulation.Settings settings) {
        simulation.configure(settings);
        return settings;
    }

    /** Returns the settings and current boost multipliers for active memes. */
    @GetMapping("/state")
    CrowdSimulation.State state() {
        return simulation.state();
    }
}
