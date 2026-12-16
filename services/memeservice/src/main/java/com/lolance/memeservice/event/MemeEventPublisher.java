package com.lolance.memeservice.event;

public interface MemeEventPublisher {

    void publishMemeListed(MemeListed event);

    void publishMemeDelisted(MemeDelisted event);

    void publishHypeEvent(HypeEvent event);

    void publishNewsPublished(NewsPublished event);
}
