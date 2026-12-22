package io.lolance.notification.bot;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.TelegramApiClient;
import io.lolance.notification.observability.LogMasker;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class TelegramBotPoller {

    private static final Logger log = LoggerFactory.getLogger(TelegramBotPoller.class);
    private static final LogMasker MASKER = new LogMasker();
    private static final int MAX_START_ATTEMPTS_PER_WINDOW = 10;

    private final TelegramApiClient apiClient;
    private final TelegramCommandRouter commandRouter;
    private final NotificationProperties props;
    private final Duration errorBackoff;
    private final Cache<Long, AtomicInteger> startAttemptCounters = Caffeine.newBuilder()
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .maximumSize(50_000)
            .build();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("telegram-poller-", 0).factory()
    );

    private volatile int offset = 0;
    private volatile boolean running = false;

    @Autowired
    public TelegramBotPoller(TelegramApiClient apiClient, TelegramCommandRouter commandRouter, NotificationProperties props) {
        this(apiClient, commandRouter, props, Duration.ofSeconds(5));
    }

    TelegramBotPoller(TelegramApiClient apiClient,
                      TelegramCommandRouter commandRouter,
                      NotificationProperties props,
                      Duration errorBackoff) {
        this.apiClient = apiClient;
        this.commandRouter = commandRouter;
        this.props = props;
        this.errorBackoff = errorBackoff != null ? errorBackoff : Duration.ZERO;
    }

    @PostConstruct
    public void start() {
        if (!props.telegram().polling().enabled() || !"telegram".equals(props.sender())) {
            log.info("Telegram polling disabled (sender={}, polling.enabled={})", props.sender(), props.telegram().polling().enabled());
            return;
        }

        running = true;
        executor.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
        log.info("Telegram bot poller started");
    }

    private void poll() {
        if (!running) return;
        pollOnce();
    }

    @SuppressWarnings("unchecked")
    void pollOnce() {
        try {
            var response = apiClient.getUpdates(offset, 100, 25);
            if (response.statusCode() != 200) {
                log.warn("getUpdates returned status {}", response.statusCode());
                return;
            }

            var result = (java.util.List<Map<String, Object>>) response.parsed().get("result");
            if (result == null) return;

            for (var update : result) {
                int updateId = ((Number) update.get("update_id")).intValue();
                try {
                    processUpdate(update);
                    offset = updateId + 1;
                } catch (Exception e) {
                    log.error("Failed processing Telegram update {}: {}", updateId, MASKER.mask(e.getMessage()));
                    sleepBackoff();
                    break;
                }
            }
        } catch (Exception e) {
            log.error("Error polling Telegram updates: {}", MASKER.mask(e.getMessage()));
            sleepBackoff();
        }
    }

    private void sleepBackoff() {
        long millis = errorBackoff.toMillis();
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private void processUpdate(Map<String, Object> update) {
        var message = (Map<String, Object>) update.get("message");
        if (message == null) return;

        var chat = (Map<String, Object>) message.get("chat");
        if (chat == null) return;

        long chatId = ((Number) chat.get("id")).longValue();
        Object chatTypeObj = chat.get("type");
        String chatType = chatTypeObj != null ? chatTypeObj.toString() : null;
        if (!"private".equals(chatType) || chatId <= 0) {
            log.debug("Ignoring non-private Telegram update: chat={}, type={}",
                    LogMasker.maskChatId(chatId), LogMasker.sanitizeLogValue(chatType));
            return;
        }
        String text = (String) message.get("text");
        if (text == null) return;

        String[] parts = text.trim().split("\\s+");
        String command = parts[0].toLowerCase();
        String[] args = java.util.Arrays.copyOfRange(parts, 1, parts.length);

        Optional<String> response = switch (command) {
            case "/start" -> handleRateLimitedStart(args, chatId, (String) chat.get("username"));
            case "/stop" -> commandRouter.handleStop(chatId);
            case "/status" -> commandRouter.handleStatus(chatId);
            case "/help" -> commandRouter.handleHelp();
            default -> Optional.empty();
        };

        response.ifPresent(r -> {
            try {
                apiClient.sendMessage(chatId, r, "HTML");
            } catch (Exception e) {
                log.error("Failed to send response to chat {}: {}", LogMasker.maskChatId(chatId), MASKER.mask(e.getMessage()));
            }
        });
    }

    private Optional<String> handleRateLimitedStart(String[] args, long chatId, String username) {
        if (args.length == 1) {
            AtomicInteger attempts = startAttemptCounters.get(chatId, ignored -> new AtomicInteger(0));
            if (attempts.incrementAndGet() > MAX_START_ATTEMPTS_PER_WINDOW) {
                log.warn("Rate-limited /start link attempts for chat={}", LogMasker.maskChatId(chatId));
                return Optional.of("⚠️ Слишком много попыток привязки. Подождите 10 минут и попробуйте снова.");
            }
        }
        return commandRouter.handleStart(args, chatId, username);
    }

    @PreDestroy
    public void stop() {
        running = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("Telegram bot poller stopped");
    }
}
