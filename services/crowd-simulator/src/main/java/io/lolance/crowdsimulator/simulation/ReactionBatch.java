package io.lolance.crowdsimulator.simulation;

public record ReactionBatch(String ticker, ReactionType type, int count) {
    public ReactionBatch {
        if (ticker == null || ticker.isBlank() || type == null || count < 1 || count > 100_000) {
            throw new IllegalArgumentException("Invalid reaction batch");
        }
    }
}
