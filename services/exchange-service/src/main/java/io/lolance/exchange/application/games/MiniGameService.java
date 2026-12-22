package io.lolance.exchange.application.games;

import io.lolance.exchange.api.dto.MiniGameDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.domain.enums.MiniGameType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.MiniGameRound;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.MiniGameRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class MiniGameService {
    private static final int DEFAULT_HISTORY_LIMIT = 30;
    private static final int MAX_HISTORY_LIMIT = 100;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    private final AccountRepository accountRepository;
    private final PlayerRepository playerRepository;
    private final MiniGameRepository miniGameRepository;
    private final MemeEventService memeEventService;
    private final TransactionTemplate tx;
    private final MiniGameEngine engine;
    private final long minStakeMinor;
    private final long maxStakeMinor;
    private final long treasurySeedMinor;

    @Autowired
    public MiniGameService(
            AccountRepository accountRepository,
            PlayerRepository playerRepository,
            MiniGameRepository miniGameRepository,
            MemeEventService memeEventService,
            TransactionTemplate tx,
            @Value("${exchange.games.min-stake-minor:100}") long minStakeMinor,
            @Value("${exchange.games.max-stake-minor:500000}") long maxStakeMinor,
            @Value("${exchange.games.treasury-seed-minor:500000000}") long treasurySeedMinor
    ) {
        this(accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(), minStakeMinor, maxStakeMinor, treasurySeedMinor);
    }

    MiniGameService(
            AccountRepository accountRepository,
            PlayerRepository playerRepository,
            MiniGameRepository miniGameRepository,
            MemeEventService memeEventService,
            TransactionTemplate tx,
            MiniGameEngine engine,
            long minStakeMinor,
            long maxStakeMinor,
            long treasurySeedMinor
    ) {
        if (minStakeMinor <= 0 || maxStakeMinor < minStakeMinor) {
            throw new IllegalArgumentException("Invalid mini-game stake bounds");
        }
        if (treasurySeedMinor < 0) {
            throw new IllegalArgumentException("exchange.games.treasury-seed-minor must be >= 0");
        }
        this.accountRepository = accountRepository;
        this.playerRepository = playerRepository;
        this.miniGameRepository = miniGameRepository;
        this.memeEventService = memeEventService;
        this.tx = tx;
        this.engine = engine;
        this.minStakeMinor = minStakeMinor;
        this.maxStakeMinor = maxStakeMinor;
        this.treasurySeedMinor = treasurySeedMinor;
    }

    public MiniGameDtos.MiniGameStateResponse getState(UUID playerId) {
        return tx.execute(status -> {
            requirePlayablePlayer(playerId);
            Instant now = Instant.now();
            UUID treasuryId = ensureSeededTreasury(now);
            Account playerAccount = requireAccount(playerId);
            Account treasuryAccount = requireAccount(treasuryId);
            MiniGameRepository.PlayerStats stats = miniGameRepository.computePlayerStats(playerId);
            List<MiniGameDtos.MiniGameRoundResponse> recent = miniGameRepository
                    .findRecentByPlayer(playerId, null, DEFAULT_HISTORY_LIMIT)
                    .stream()
                    .map(MiniGameService::toResponse)
                    .toList();

            return new MiniGameDtos.MiniGameStateResponse(
                    playerAccount.balanceMinor(),
                    playerAccount.reservedMinor(),
                    playerAccount.availableMinor(),
                    treasuryAccount.balanceMinor(),
                    configResponse(),
                    new MiniGameDtos.MiniGameStatsResponse(
                            stats.totalRounds(),
                            stats.wonRounds(),
                            stats.totalWageredMinor(),
                            stats.totalPayoutMinor(),
                            stats.netProfitMinor(),
                            stats.biggestWinMinor()
                    ),
                    recent
            );
        });
    }

    public List<MiniGameDtos.MiniGameRoundResponse> getHistory(UUID playerId, String gameTypeRaw, int limit) {
        requirePlayablePlayer(playerId);
        MiniGameType gameType = parseOptionalGameType(gameTypeRaw);
        int boundedLimit = Math.max(1, Math.min(MAX_HISTORY_LIMIT, limit <= 0 ? DEFAULT_HISTORY_LIMIT : limit));
        return miniGameRepository.findRecentByPlayer(playerId, gameType, boundedLimit)
                .stream()
                .map(MiniGameService::toResponse)
                .toList();
    }

    public MiniGameDtos.MiniGameRoundResponse playRoulette(
            UUID playerId,
            String idempotencyKeyRaw,
            MiniGameDtos.RoulettePlayRequest request
    ) {
        if (request == null || request.stakeMinor() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "stakeMinor is required");
        }
        long stakeMinor = validateStake(request.stakeMinor());
        MiniGameEngine.RouletteColor color = MiniGameEngine.parseRouletteColor(request.color());
        long maxPayout = MiniGameEngine.computePayoutMinor(stakeMinor, MiniGameEngine.rouletteMultiplierBps(color));
        return executeRound(
                playerId,
                MiniGameType.ROULETTE,
                idempotencyKeyRaw,
                stakeMinor,
                maxPayout,
                color.name(),
                () -> engine.playRoulette(stakeMinor, color)
        );
    }

    public MiniGameDtos.MiniGameRoundResponse playUpgrader(
            UUID playerId,
            String idempotencyKeyRaw,
            MiniGameDtos.UpgraderPlayRequest request
    ) {
        if (request == null || request.stakeMinor() == null || request.targetMultiplierBps() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "stakeMinor and targetMultiplierBps are required");
        }
        long stakeMinor = validateStake(request.stakeMinor());
        int targetBps = request.targetMultiplierBps();
        // Validates multiplier bounds eagerly before locking accounts
        MiniGameEngine.upgraderWinChanceBps(targetBps);
        long maxPayout = MiniGameEngine.computePayoutMinor(stakeMinor, targetBps);
        return executeRound(
                playerId,
                MiniGameType.UPGRADER,
                idempotencyKeyRaw,
                stakeMinor,
                maxPayout,
                String.valueOf(targetBps),
                () -> engine.playUpgrader(stakeMinor, targetBps)
        );
    }

    public MiniGameDtos.MiniGameRoundResponse playSlots(
            UUID playerId,
            String idempotencyKeyRaw,
            MiniGameDtos.SlotsPlayRequest request
    ) {
        if (request == null || request.stakeMinor() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "stakeMinor is required");
        }
        long stakeMinor = validateStake(request.stakeMinor());
        long maxPayout = MiniGameEngine.computePayoutMinor(stakeMinor, MiniGameEngine.SLOTS_MAX_MULTIPLIER_BPS);
        return executeRound(
                playerId,
                MiniGameType.SLOTS,
                idempotencyKeyRaw,
                stakeMinor,
                maxPayout,
                "SPIN",
                () -> engine.playSlots(stakeMinor)
        );
    }

    private MiniGameDtos.MiniGameRoundResponse executeRound(
            UUID playerId,
            MiniGameType gameType,
            String idempotencyKeyRaw,
            long stakeMinor,
            long maxPayoutMinor,
            String selection,
            OutcomeSupplier outcomeSupplier
    ) {
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyRaw);
        try {
            return tx.execute(status -> {
                requirePlayablePlayer(playerId);
                if (idempotencyKey != null) {
                    Optional<MiniGameRound> existing = miniGameRepository
                            .findByPlayerAndIdempotencyKey(playerId, idempotencyKey);
                    if (existing.isPresent()) {
                        return toResponse(existing.get());
                    }
                }

                Instant now = Instant.now();
                UUID treasuryId = ensureSeededTreasury(now);
                if (playerId.equals(treasuryId)) {
                    throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "System Treasury cannot play mini-games");
                }

                // Lock both accounts in deterministic UUID order to prevent deadlocks.
                LockedPair locked = lockPair(playerId, treasuryId);
                Account playerAccount = locked.player();
                Account treasuryAccount = locked.treasury();

                if (playerAccount.availableMinor() < stakeMinor) {
                    throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS",
                            "Недостаточно свободных средств для ставки");
                }

                long maxTreasuryExposure = Math.max(0L, maxPayoutMinor - stakeMinor);
                if (treasuryAccount.availableMinor() < maxTreasuryExposure) {
                    throw new ApiException(HttpStatus.CONFLICT, "TREASURY_INSUFFICIENT_FUNDS",
                            "В банке System Treasury недостаточно средств для покрытия возможного выигрыша");
                }

                MiniGameEngine.GameOutcome outcome = outcomeSupplier.get();
                long netMinor = Math.subtractExact(outcome.payoutMinor(), stakeMinor);
                long newPlayerBalance = Math.addExact(playerAccount.balanceMinor(), netMinor);
                long newTreasuryBalance = Math.subtractExact(treasuryAccount.balanceMinor(), netMinor);

                if (newPlayerBalance < playerAccount.reservedMinor()) {
                    throw new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_FUNDS",
                            "Ставка затрагивает зарезервированные средства");
                }
                if (newTreasuryBalance < treasuryAccount.reservedMinor()) {
                    throw new ApiException(HttpStatus.CONFLICT, "TREASURY_INSUFFICIENT_FUNDS",
                            "Недостаточно средств в System Treasury");
                }

                accountRepository.updateBalance(playerId, newPlayerBalance, playerAccount.reservedMinor());
                accountRepository.updateBalance(treasuryId, newTreasuryBalance, treasuryAccount.reservedMinor());

                MiniGameRound round = new MiniGameRound(
                        UUID.randomUUID(),
                        playerId,
                        gameType,
                        stakeMinor,
                        outcome.payoutMinor(),
                        netMinor,
                        outcome.won(),
                        outcome.multiplierBps(),
                        selection,
                        outcome.outcomeCode(),
                        outcome.outcomeDetail(),
                        newPlayerBalance,
                        newTreasuryBalance,
                        idempotencyKey,
                        now
                );
                miniGameRepository.insertRound(round);
                return toResponse(round);
            });
        } catch (DuplicateKeyException dup) {
            if (idempotencyKey != null) {
                return miniGameRepository.findByPlayerAndIdempotencyKey(playerId, idempotencyKey)
                        .map(MiniGameService::toResponse)
                        .orElseThrow(() -> dup);
            }
            throw dup;
        }
    }

    private UUID ensureSeededTreasury(Instant now) {
        UUID treasuryId = memeEventService.ensureSystemPlayer(now);
        if (treasurySeedMinor > 0 && miniGameRepository.tryClaimTreasurySeed(treasurySeedMinor, now)) {
            Account treasury = accountRepository.findByPlayerIdForUpdate(treasuryId)
                    .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                            "TREASURY_ACCOUNT_MISSING", "System Treasury account not found"));
            accountRepository.updateBalance(
                    treasuryId,
                    Math.addExact(treasury.balanceMinor(), treasurySeedMinor),
                    treasury.reservedMinor()
            );
        }
        return treasuryId;
    }

    private LockedPair lockPair(UUID playerId, UUID treasuryId) {
        boolean playerFirst = playerId.compareTo(treasuryId) < 0;
        UUID firstId = playerFirst ? playerId : treasuryId;
        UUID secondId = playerFirst ? treasuryId : playerId;

        Account first = accountRepository.findByPlayerIdForUpdate(firstId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "Account not found: " + firstId));
        Account second = accountRepository.findByPlayerIdForUpdate(secondId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "Account not found: " + secondId));

        return playerFirst ? new LockedPair(first, second) : new LockedPair(second, first);
    }

    private Player requirePlayablePlayer(UUID playerId) {
        Player player = playerRepository.findById(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAYER_NOT_FOUND", "Player not found"));
        if (player.kind() == PlayerKind.SYSTEM || player.kind() == PlayerKind.MARKET_MAKER) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "System and market-maker accounts cannot play mini-games");
        }
        return player;
    }

    private Account requireAccount(UUID playerId) {
        return accountRepository.findByPlayerId(playerId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account not found"));
    }

    private long validateStake(long stakeMinor) {
        if (stakeMinor < minStakeMinor) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "Минимальная ставка: " + minStakeMinor + " minor");
        }
        if (stakeMinor > maxStakeMinor) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "Максимальная ставка: " + maxStakeMinor + " minor");
        }
        return stakeMinor;
    }

    private static MiniGameType parseOptionalGameType(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        try {
            return MiniGameType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "gameType must be ROULETTE, UPGRADER or SLOTS");
        }
    }

    private static String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "Idempotency-Key must be at most " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        return trimmed;
    }

    private MiniGameDtos.MiniGameConfigResponse configResponse() {
        return new MiniGameDtos.MiniGameConfigResponse(
                minStakeMinor,
                maxStakeMinor,
                MiniGameEngine.UPGRADER_RTP_BPS,
                MiniGameEngine.UPGRADER_MIN_MULTIPLIER_BPS,
                MiniGameEngine.UPGRADER_MAX_MULTIPLIER_BPS,
                MiniGameEngine.ROULETTE_RED_BLACK_MULTIPLIER_BPS,
                MiniGameEngine.ROULETTE_GREEN_MULTIPLIER_BPS,
                MiniGameEngine.SLOTS_MAX_MULTIPLIER_BPS
        );
    }

    private static MiniGameDtos.MiniGameRoundResponse toResponse(MiniGameRound r) {
        return new MiniGameDtos.MiniGameRoundResponse(
                r.id(),
                r.gameType(),
                r.stakeMinor(),
                r.payoutMinor(),
                r.netMinor(),
                r.won(),
                r.multiplierBps(),
                r.selection(),
                r.outcomeCode(),
                r.outcomeDetail(),
                r.balanceAfterMinor(),
                r.treasuryBalanceAfterMinor(),
                r.createdAt()
        );
    }

    private record LockedPair(Account player, Account treasury) {
    }

    @FunctionalInterface
    private interface OutcomeSupplier {
        MiniGameEngine.GameOutcome get();
    }
}
