package io.lolance.hypenews.service;

import org.springframework.stereotype.Component;

@Component
public class NewsLatency {
    private volatile long latencyMs;

    public void configure(long latencyMs) {
        this.latencyMs = latencyMs;
    }

    public void await() throws InterruptedException {
        long delay = latencyMs;
        if (delay > 0) {
            Thread.sleep(delay);
        }
    }
}
