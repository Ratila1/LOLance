package io.lolance.notification.bot;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

import static io.lolance.notification.db.Tables.LINK_CODES;
import static io.lolance.notification.db.Tables.TELEGRAM_LINKS;

@Service
public class LinkCodeService {

    private final DSLContext dsl;
    private final SecureRandom random = new SecureRandom();

    public LinkCodeService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public LinkCodeResult.Success findActiveOrIssue(UUID playerId) {
        var existing = dsl.select(LINK_CODES.CODE, LINK_CODES.EXPIRES_AT)
                .from(LINK_CODES)
                .where(LINK_CODES.PLAYER_ID.eq(playerId))
                .and(LINK_CODES.EXPIRES_AT.greaterThan(Instant.now()))
                .orderBy(LINK_CODES.EXPIRES_AT.desc())
                .limit(1)
                .fetchOne();
        if (existing != null) {
            return new LinkCodeResult.Success(
                    existing.get(LINK_CODES.CODE),
                    existing.get(LINK_CODES.EXPIRES_AT)
            );
        }
        return issue(playerId);
    }

    @Transactional
    public LinkCodeResult.Success issue(UUID playerId) {
        // Delete old codes for this player
        dsl.deleteFrom(LINK_CODES)
                .where(LINK_CODES.PLAYER_ID.eq(playerId))
                .execute();

        Instant expiresAt = Instant.now().plusSeconds(600); // 10 minutes
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = generateCode();
            int inserted = dsl.insertInto(LINK_CODES)
                    .columns(LINK_CODES.CODE, LINK_CODES.PLAYER_ID, LINK_CODES.EXPIRES_AT)
                    .values(code, playerId, expiresAt)
                    .onConflict(LINK_CODES.CODE)
                    .doNothing()
                    .execute();
            if (inserted == 1) {
                return new LinkCodeResult.Success(code, expiresAt);
            }
        }
        throw new IllegalStateException("Failed to generate unique link code");
    }

    @Transactional
    public RedeemResult redeem(String code, long chatId) {
        var linkCode = dsl.select(LINK_CODES.PLAYER_ID, LINK_CODES.EXPIRES_AT)
                .from(LINK_CODES)
                .where(LINK_CODES.CODE.eq(code))
                .forUpdate()
                .fetchOne();

        if (linkCode == null) {
            return RedeemResult.Invalid.INSTANCE;
        }

        Instant expiresAt = linkCode.get(LINK_CODES.EXPIRES_AT);
        if (expiresAt.isBefore(Instant.now())) {
            dsl.deleteFrom(LINK_CODES).where(LINK_CODES.CODE.eq(code)).execute();
            return RedeemResult.Invalid.INSTANCE;
        }

        UUID playerId = linkCode.get(LINK_CODES.PLAYER_ID);

        // Check if chat is already linked to another player
        UUID otherPlayerId = dsl.select(TELEGRAM_LINKS.PLAYER_ID)
                .from(TELEGRAM_LINKS)
                .where(TELEGRAM_LINKS.CHAT_ID.eq(chatId))
                .fetchOne(TELEGRAM_LINKS.PLAYER_ID);

        if (otherPlayerId != null && !otherPlayerId.equals(playerId)) {
            return new RedeemResult.ChatTakenByOther(otherPlayerId);
        }

        // Delete the code
        dsl.deleteFrom(LINK_CODES).where(LINK_CODES.CODE.eq(code)).execute();

        // Upsert telegram_links
        Instant now = Instant.now();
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