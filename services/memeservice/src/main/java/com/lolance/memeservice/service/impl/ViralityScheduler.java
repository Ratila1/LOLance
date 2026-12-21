package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.service.ViralityService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically advances synthetic virality metrics and snapshots for active memes.
 */
@Component
@RequiredArgsConstructor
public class ViralityScheduler {

    private final ViralityService viralityService;

    @Value("${meme.virality.enabled:false}")
    private boolean enabled = false;

    @Scheduled(
        initialDelayString = "${meme.virality.initial-delay-ms:5000}",
        fixedDelayString = "${meme.virality.tick-delay-ms:30000}"
    )
    public void tick() {
        if (enabled) {
            viralityService.updateViralityTick();
        }
    }
}
