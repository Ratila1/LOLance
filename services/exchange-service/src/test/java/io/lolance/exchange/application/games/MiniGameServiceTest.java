package io.lolance.exchange.application.games;

import io.lolance.exchange.api.dto.MiniGameDtos;
import io.lolance.exchange.api.error.ApiException;
import io.lolance.exchange.application.core.MemeEventService;
import io.lolance.exchange.domain.enums.MiniGameType;
import io.lolance.exchange.domain.enums.PlayerKind;
import io.lolance.exchange.domain.enums.PlayerStatus;
import io.lolance.exchange.domain.model.Account;
import io.lolance.exchange.domain.model.MiniGameRound;
import io.lolance.exchange.domain.model.Player;
import io.lolance.exchange.infrastructure.persistence.AccountRepository;
import io.lolance.exchange.infrastructure.persistence.MiniGameRepository;
import io.lolance.exchange.infrastructure.persistence.PlayerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MiniGameServiceTest {
    private AccountRepository accountRepository;
    private PlayerRepository playerRepository;
    private MiniGameRepository miniGameRepository;
    private MemeEventService memeEventService;
    private TransactionTemplate tx;

    private UUID playerId;
    private UUID treasuryId;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        playerRepository = mock(PlayerRepository.class);
        miniGameRepository = mock(MiniGameRepository.class);
        memeEventService = mock(MemeEventService.class);
        tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });

        playerId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        treasuryId = UUID.fromString("00000000-0000-0000-0000-000000000002");

        when(playerRepository.findById(playerId)).thenReturn(Optional.of(
                new Player(playerId, "Capy", PlayerKind.HUMAN, PlayerStatus.ACTIVE, null, null, Instant.now(), Instant.now())
        ));
        when(memeEventService.ensureSystemPlayer(any())).thenReturn(treasuryId);
        when(miniGameRepository.tryClaimTreasurySeed(anyLong(), any())).thenReturn(false);
    }

    @Test
    void rouletteWinTransfersFromSystemTreasuryToPlayer() {
        when(accountRepository.findByPlayerIdForUpdate(playerId)).thenReturn(Optional.of(new Account(playerId, 10_000, 2_000)));
        when(accountRepository.findByPlayerIdForUpdate(treasuryId)).thenReturn(Optional.of(new Account(treasuryId, 100_000, 0)));

        MiniGameService service = new MiniGameService(
                accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(bound -> 1), 100, 500_000, 500_000_000L
        );

        MiniGameDtos.MiniGameRoundResponse res = service.playRoulette(
                playerId, "idem-1", new MiniGameDtos.RoulettePlayRequest(1_000L, "RED")
        );

        assertTrue(res.won());
        assertEquals(2_000L, res.payoutMinor());
        assertEquals(1_000L, res.netMinor());
        assertEquals(11_000L, res.balanceAfterMinor());
        assertEquals(99_000L, res.treasuryBalanceAfterMinor());
        verify(accountRepository).updateBalance(playerId, 11_000L, 2_000L);
        verify(accountRepository).updateBalance(treasuryId, 99_000L, 0L);
        verify(miniGameRepository).insertRound(any(MiniGameRound.class));
    }

    @Test
    void rejectsWhenPlayerAvailableFundsCannotCoverStake() {
        when(accountRepository.findByPlayerIdForUpdate(playerId)).thenReturn(Optional.of(new Account(playerId, 5_000, 4_500)));
        when(accountRepository.findByPlayerIdForUpdate(treasuryId)).thenReturn(Optional.of(new Account(treasuryId, 100_000, 0)));

        MiniGameService service = new MiniGameService(
                accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(bound -> 1), 100, 500_000, 500_000_000L
        );

        ApiException ex = assertThrows(ApiException.class, () ->
                service.playRoulette(playerId, null, new MiniGameDtos.RoulettePlayRequest(1_000L, "RED")));
        assertEquals("INSUFFICIENT_FUNDS", ex.code());
        verify(accountRepository, never()).updateBalance(any(), anyLong(), anyLong());
    }

    @Test
    void rejectsWhenTreasuryCannotCoverMaxPotentialWin() {
        when(accountRepository.findByPlayerIdForUpdate(playerId)).thenReturn(Optional.of(new Account(playerId, 10_000, 0)));
        when(accountRepository.findByPlayerIdForUpdate(treasuryId)).thenReturn(Optional.of(new Account(treasuryId, 10_000, 0)));

        MiniGameService service = new MiniGameService(
                accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(bound -> 0), 100, 500_000, 500_000_000L
        );

        ApiException ex = assertThrows(ApiException.class, () ->
                service.playRoulette(playerId, null, new MiniGameDtos.RoulettePlayRequest(1_000L, "GREEN")));
        assertEquals("TREASURY_INSUFFICIENT_FUNDS", ex.code());
        verify(accountRepository, never()).updateBalance(any(), anyLong(), anyLong());
    }

    @Test
    void returnsExistingRoundOnIdempotencyReplay() {
        MiniGameRound cached = new MiniGameRound(
                UUID.randomUUID(), playerId, MiniGameType.SLOTS, 500, 0, -500, false, 0,
                "SPIN", "NO_MATCH", "reels=CHERRY,LEMON,BELL;combo=NO_MATCH",
                9_500, 100_500, "dup-key", Instant.now()
        );
        when(miniGameRepository.findByPlayerAndIdempotencyKey(playerId, "dup-key")).thenReturn(Optional.of(cached));

        MiniGameService service = new MiniGameService(
                accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(bound -> 99), 100, 500_000, 500_000_000L
        );

        MiniGameDtos.MiniGameRoundResponse res = service.playSlots(
                playerId, "dup-key", new MiniGameDtos.SlotsPlayRequest(500L)
        );
        assertEquals(cached.id(), res.roundId());
        verify(accountRepository, never()).updateBalance(any(), anyLong(), anyLong());
    }

    @Test
    void getStateSeedsTreasuryOnceAndReturnsSummary() {
        when(miniGameRepository.tryClaimTreasurySeed(anyLong(), any())).thenReturn(true);
        when(accountRepository.findByPlayerIdForUpdate(treasuryId)).thenReturn(Optional.of(new Account(treasuryId, 0, 0)));
        when(accountRepository.findByPlayerId(playerId)).thenReturn(Optional.of(new Account(playerId, 10_000, 500)));
        when(accountRepository.findByPlayerId(treasuryId)).thenReturn(Optional.of(new Account(treasuryId, 1_000_000, 0)));
        when(miniGameRepository.computePlayerStats(playerId)).thenReturn(new MiniGameRepository.PlayerStats(2, 1, 200, 400, 200, 400));
        when(miniGameRepository.findRecentByPlayer(playerId, null, 30)).thenReturn(List.of());

        MiniGameService service = new MiniGameService(
                accountRepository, playerRepository, miniGameRepository, memeEventService, tx,
                new MiniGameEngine(bound -> 0), 100, 500_000, 1_000_000L
        );

        MiniGameDtos.MiniGameStateResponse state = service.getState(playerId);
        verify(accountRepository).updateBalance(treasuryId, 1_000_000L, 0L);
        assertEquals(9_500L, state.availableMinor());
        assertEquals(1_000_000L, state.treasuryBalanceMinor());
        assertEquals(2L, state.stats().totalRounds());
    }
}
