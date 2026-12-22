package com.lolance.memeservice.event;

/**
 * Internal Spring domain event signaling that an active meme has met the exchange
 * listing criteria and should be published to {@link KafkaTopics#MEME_PUBLISH}.
 */
public record MemeExchangePublishRequested(MemeListed event) {
}
