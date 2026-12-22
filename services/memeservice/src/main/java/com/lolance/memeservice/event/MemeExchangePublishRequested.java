package com.lolance.memeservice.event;

import io.lolance.contracts.events.MemeListed;

/**
 * Internal Spring domain event signaling that an active meme has met the exchange
 * listing criteria and should be published to {@link io.lolance.contracts.Topics#MEME_PUBLISH}.
 */
public record MemeExchangePublishRequested(MemeListed event) {
}
