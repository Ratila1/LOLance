package io.lolance.crowdsimulator;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin")
class CrowdAdminController {
    private final CrowdSimulation simulation;

    CrowdAdminController(CrowdSimulation simulation) {
        this.simulation = simulation;
    }

    @PostMapping("/viral/{ticker}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void boost(@PathVariable @Pattern(regexp = "[A-Z0-9]{2,8}") String ticker,
               @RequestParam(defaultValue = "30") @Min(1) @Max(100) int multiplier,
               @RequestParam(defaultValue = "60") @Min(1) @Max(3600) int durationSec) {
        if (!simulation.boost(ticker, multiplier, durationSec)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Inactive ticker");
        }
    }

    @PostMapping("/config")
    CrowdSimulation.Settings configure(@Valid @RequestBody CrowdSimulation.Settings settings) {
        simulation.configure(settings);
        return settings;
    }

    @GetMapping("/state")
    CrowdSimulation.State state() {
        return simulation.state();
    }
}
