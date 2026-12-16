package io.lolance.notification.bot;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Random;
import java.util.UUID;

import static io.lolance.notification.db.Tables.LINK_CODES;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Service
public class LinkCodeService {

    private final DSLContext dsl;
    private final Random random = new Random();

    public LinkCodeService(DSLContext dsl) {
        this.dsl = dsl;
    }

    private OffsetDateTime toOffsetDateTime(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    @Transactional
    public LinkCodeResult.Success issue(UUID playerId) {
        // Delete old codes for this player
        dsl.deleteFrom(LINK_CODES)
                .where(LINK_CODES.PLAYER_ID.eq(playerId))
                .execute();

        String code = generateCode();
        Instant expiresAt = Instant.now().plusSeconds(600); // 10 minutes

        dsl.insertInto(LINK_CODES)
                .columns(LINK_CODES.CODE, LINK_CODES.PLAYER_ID, LINK_CODES.EXPIRES_AT)
                .values(code, playerId, toOffsetDateTime(expiresAt))
                .execute();

        return new LinkCodeResult.Success(code, expiresAt);
    }

    @Transactional
    public RedeemResult redeem(String code, long chatId) {
        var linkCode = dsl.selectFrom(LINK_CODES)
                .where(LINK_CODES.CODE.eq(code))
                .fetchOne();

        if (linkCode == null) {
            return RedeemResult.Invalid.INSTANCE;
        }

        OffsetDateTime expiresAt = linkCode.get(LINK_CODES.EXPIRES_AT);
        if (expiresAt.toInstant().isBefore(Instant.now())) {
            dsl.deleteFrom(LINK_CODES).where(LINK_CODES.CODE.eq(code)).execute();
            return RedeemResult.Invalid.INSTANCE;
        }

        UUID playerId = linkCode.get(LINK_CODES.PLAYER_ID);

        // Check if chat is already linked to another player
        var existingLink = dsl.selectFrom(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .fetchOne();

        if (existingLink != null) {
            UUID otherPlayerId = existingLink.get(TELEGRAM_LINKS.PLAYER_ID);
            if (!otherPlayerId.equals(playerId)) {
                return new RedeemResult.ChatTakenByOther(otherPlayerId);
            }
        }

        // Delete the code
        dsl.deleteFrom(LINK_CODES).where(LINK_CODES.CODE.eq(code)).execute();

        // Upsert telegram_links
        OffsetDateTime now = toOffsetDateTime(Instant.now());
        dsl.insertInto(TELEGRAM_LINKS)
                .columns(TELEGRAM_LINKS.PLAYER_ID, TELEGRAM_LINKS.CHAT_ID, TELEGRAM_LINKS.CREATED_AT, TELEGRAM_LINKS.UPDATED_AT)
                .values(playerId, chatId, now, now)
                .onConflict(TELEGRAM_LINKS.PLAYER_ID)
                .doUpdate()
                .set(TELEGRAM_LINKS.CHAT_ID, chatId)
                .set(TELEGRAM_LINKS.UPDATED_AT, now)
                .execute();

        return RedeemResult.Linked.INSTANCE;
    }

    private String generateCode() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // No confusing chars
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(chars.charAt(random.nextInt(chars.length())));
        }
        return sb.toString();
    }

    public sealed interface LinkCodeResult permits LinkCodeResult.Success {
        record Success(String code, Instant expiresAt) implements LinkCodeResult {}
    }

    public sealed interface RedeemResult permits RedeemResult.Linked, RedeemResult.Invalid, RedeemResult.ChatTakenByOther {
        record Linked() implements RedeemResult {
            static final Linked INSTANCE = new Linked();
        }
        record Invalid() implements RedeemResult {
            static final Invalid INSTANCE = new Invalid();
        }
        record ChatTakenByOther(UUID otherPlayerId) implements RedeemResult {}
    }
}