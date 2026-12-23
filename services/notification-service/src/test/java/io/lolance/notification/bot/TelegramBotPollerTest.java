package io.lolance.notification.bot;

import io.lolance.notification.config.NotificationProperties;
import io.lolance.notification.dispatch.TelegramApiClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TelegramBotPollerTest {

    @Test
    void offsetDoesNotAdvanceWhenUpdateProcessingFailsAndRetriesOnNextPoll() {
        var apiClient = mock(TelegramApiClient.class);
        var commandRouter = mock(TelegramCommandRouter.class);
        var telegramProps = new NotificationProperties.Telegram(
                "https://api.telegram.org", "token", "bot",
                new NotificationProperties.Telegram.Polling(false), null);
        var props = new NotificationProperties("telegram", null, telegramProps, null, null, null, null, null, null, null, null);
        var poller = new TelegramBotPoller(apiClient, commandRouter, props, Duration.ZERO);

        Map<String, Object> update = Map.of(
                "update_id", 101,
                "message", Map.of(
                        "chat", Map.of("id", 555L, "type", "private", "username", "alice"),
                        "text", "/start CODE1234"
                )
        );
        var updatesResponse = new TelegramApiClient.TelegramResponse(200, "{}", Map.of("ok", true, "result", List.of(update)));

        when(apiClient.getUpdates(anyInt(), eq(100), eq(25))).thenReturn(updatesResponse);
        when(commandRouter.handleStart(any(String[].class), eq(555L), eq("alice")))
                .thenThrow(new RuntimeException("Transient DB error"))
                .thenReturn(Optional.of("Linked!"));
        when(apiClient.sendMessage(anyLong(), anyString(), anyString()))
                .thenReturn(new TelegramApiClient.TelegramResponse(200, "{\"ok\":true}", Map.of("ok", true)));

        // First poll fails -> offset remains 0
        poller.pollOnce();
        // Second poll retries with offset 0 -> succeeds and advances offset to 102
        poller.pollOnce();
        // Third poll uses offset 102
        poller.pollOnce();

        verify(apiClient, times(2)).getUpdates(0, 100, 25);
        verify(apiClient).getUpdates(102, 100, 25);
    }

    @Test
    void ignoresGroupAndNonPositiveChatUpdates() {
        var apiClient = mock(TelegramApiClient.class);
        var commandRouter = mock(TelegramCommandRouter.class);
        var telegramProps = new NotificationProperties.Telegram(
                "https://api.telegram.org", "token", "bot",
                new NotificationProperties.Telegram.Polling(false), null);
        var props = new NotificationProperties("telegram", null, telegramProps, null, null, null, null, null, null, null, null);
        var poller = new TelegramBotPoller(apiClient, commandRouter, props, Duration.ZERO);

        Map<String, Object> groupUpdate = Map.of(
                "update_id", 201,
                "message", Map.of(
                        "chat", Map.of("id", -100555L, "type", "supergroup"),
                        "text", "/start CODE1234"
                )
        );
        when(apiClient.getUpdates(anyInt(), eq(100), eq(25)))
                .thenReturn(new TelegramApiClient.TelegramResponse(200, "{}", Map.of("ok", true, "result", List.of(groupUpdate))));

        poller.pollOnce();

        verify(commandRouter, times(0)).handleStart(any(String[].class), anyLong(), org.mockito.ArgumentMatchers.nullable(String.class));
    }

    @Test
    void rateLimitsExcessiveStartLinkAttemptsPerChat() {
        var apiClient = mock(TelegramApiClient.class);
        var commandRouter = mock(TelegramCommandRouter.class);
        var telegramProps = new NotificationProperties.Telegram(
                "https://api.telegram.org", "token", "bot",
                new NotificationProperties.Telegram.Polling(false), null);
        var props = new NotificationProperties("telegram", null, telegramProps, null, null, null, null, null, null, null, null);
        var poller = new TelegramBotPoller(apiClient, commandRouter, props, Duration.ZERO);

        when(commandRouter.handleStart(any(String[].class), eq(777L), eq("alice")))
                .thenReturn(Optional.of("Invalid"));
        when(apiClient.sendMessage(anyLong(), anyString(), anyString()))
                .thenReturn(new TelegramApiClient.TelegramResponse(200, "{\"ok\":true}", Map.of("ok", true)));

        for (int i = 0; i < 11; i++) {
            Map<String, Object> update = Map.of(
                    "update_id", 300 + i,
                    "message", Map.of(
                            "chat", Map.of("id", 777L, "type", "private", "username", "alice"),
                            "text", "/start GUESS" + i
                    )
            );
            when(apiClient.getUpdates(anyInt(), eq(100), eq(25)))
                    .thenReturn(new TelegramApiClient.TelegramResponse(200, "{}", Map.of("ok", true, "result", List.of(update))));
            poller.pollOnce();
        }

        verify(commandRouter, times(10)).handleStart(any(String[].class), eq(777L), eq("alice"));
        verify(apiClient).sendMessage(eq(777L), org.mockito.ArgumentMatchers.contains("Слишком много попыток"), eq("HTML"));
    }

    private static String[] any(Class<String[]> clazz) {
        return org.mockito.ArgumentMatchers.any(clazz);
    }
}
