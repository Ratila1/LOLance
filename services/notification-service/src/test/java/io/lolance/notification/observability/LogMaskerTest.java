package io.lolance.notification.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogMaskerTest {

    private final LogMasker masker = new LogMasker();

    @Test
    void masksTelegramBotToken() {
        String input = "POST https://api.telegram.org/bot123456:ABC-DEF1234ghIkl-zyx57W2v1u123ew11/sendMessage";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("/bot***/");
        assertThat(masked).doesNotContain("123456:ABC-DEF1234ghIkl-zyx57W2v1u123ew11");
    }

    @Test
    void masksApiKey() {
        String input = "X-API-Key: lol_prod_abcdef123456";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("x-api-key=***");
        assertThat(masked).doesNotContain("lol_prod_abcdef123456");
    }

    @Test
    void masksChatId() {
        String input = "chat_id=123456789";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("chat_id=****6789");
        assertThat(masked).doesNotContain("123456789");
    }

    @Test
    void masksAuthorizationHeader() {
        String input = "Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("authorization=***");
        assertThat(masked).doesNotContain("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9");
    }

    @Test
    void masksXAdminToken() {
        String input = "X-Admin-Token: admin-secret-123";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("x-admin-token=***");
        assertThat(masked).doesNotContain("admin-secret-123");
    }

    @Test
    void masksXInternalToken() {
        String input = "X-Internal-Token: internal-secret-123";
        String masked = masker.mask(input);
        
        assertThat(masked).contains("x-internal-token=***");
        assertThat(masked).doesNotContain("internal-secret-123");
    }

    @Test
    void handlesNullInput() {
        assertThat(masker.mask(null)).isNull();
    }

    @Test
    void handlesEmptyInput() {
        assertThat(masker.mask("")).isEmpty();
    }

    @Test
    void masksNegativeChatIds() {
        assertThat(masker.mask("chat_id=-1001234567890")).isEqualTo("chat_id=-****7890");
        assertThat(masker.mask("chat_id=-900001")).isEqualTo("chat_id=-****0001");
    }

    @Test
    void sanitizesLogValues() {
        assertThat(LogMasker.sanitizeLogValue("abc\r\nFAKE_LOG=1")).isEqualTo("abc__FAKE_LOG=1");
    }

    @Test
    void masksPercentEncodedAndTrailingBotTokens() {
        assertThat(masker.mask("https://api.telegram.org/bot123456%3AABC_DEF/getUpdates"))
                .isEqualTo("https://api.telegram.org/bot***/getUpdates");
        assertThat(masker.mask("error on /bot123456:ABC_DEF"))
                .isEqualTo("error on /bot***");
    }
}