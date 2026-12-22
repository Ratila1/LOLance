package io.lolance.exchange.application.games;

import io.lolance.exchange.api.error.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniGameEngineTest {

    @Test
    void rouletteColorMappingAndPayoutsAreStandardEuropean() {
        assertEquals(MiniGameEngine.RouletteColor.GREEN, MiniGameEngine.colorOfNumber(0));
        assertEquals(MiniGameEngine.RouletteColor.RED, MiniGameEngine.colorOfNumber(1));
        assertEquals(MiniGameEngine.RouletteColor.RED, MiniGameEngine.colorOfNumber(36));
        assertEquals(MiniGameEngine.RouletteColor.BLACK, MiniGameEngine.colorOfNumber(2));
        assertEquals(MiniGameEngine.RouletteColor.BLACK, MiniGameEngine.colorOfNumber(35));

        int redCount = 0;
        int blackCount = 0;
        int greenCount = 0;
        for (int n = 0; n <= 36; n++) {
            switch (MiniGameEngine.colorOfNumber(n)) {
                case RED -> redCount++;
                case BLACK -> blackCount++;
                case GREEN -> greenCount++;
            }
        }
        assertEquals(18, redCount);
        assertEquals(18, blackCount);
        assertEquals(1, greenCount);

        MiniGameEngine greenEngine = new MiniGameEngine(bound -> 0);
        MiniGameEngine.GameOutcome greenWin = greenEngine.playRoulette(1_000, MiniGameEngine.RouletteColor.GREEN);
        assertTrue(greenWin.won());
        assertEquals(360_000, greenWin.multiplierBps());
        assertEquals(36_000, greenWin.payoutMinor());
        assertEquals("GREEN:0", greenWin.outcomeCode());

        MiniGameEngine redEngine = new MiniGameEngine(bound -> 7);
        MiniGameEngine.GameOutcome redWin = redEngine.playRoulette(500, MiniGameEngine.RouletteColor.RED);
        assertTrue(redWin.won());
        assertEquals(1_000, redWin.payoutMinor());

        MiniGameEngine.GameOutcome blackLoss = redEngine.playRoulette(500, MiniGameEngine.RouletteColor.BLACK);
        assertFalse(blackLoss.won());
        assertEquals(0, blackLoss.payoutMinor());
    }

    @Test
    void upgraderWinChanceAndOutcomesRespectRtpAndBounds() {
        assertEquals(4_800, MiniGameEngine.upgraderWinChanceBps(20_000));
        assertEquals(8_000, MiniGameEngine.upgraderWinChanceBps(12_000));
        assertEquals(960, MiniGameEngine.upgraderWinChanceBps(100_000));

        assertThrows(ApiException.class, () -> MiniGameEngine.upgraderWinChanceBps(10_000));
        assertThrows(ApiException.class, () -> MiniGameEngine.upgraderWinChanceBps(120_000));

        MiniGameEngine winEngine = new MiniGameEngine(bound -> 4_799);
        MiniGameEngine.GameOutcome win = winEngine.playUpgrader(1_000, 20_000);
        assertTrue(win.won());
        assertEquals(2_000, win.payoutMinor());
        assertTrue(win.outcomeDetail().contains("winChanceBps=4800;rollBps=4799"));

        MiniGameEngine lossEngine = new MiniGameEngine(bound -> 4_800);
        MiniGameEngine.GameOutcome loss = lossEngine.playUpgrader(1_000, 20_000);
        assertFalse(loss.won());
        assertEquals(0, loss.payoutMinor());
    }

    @Test
    void slotsEvaluationsAndExactTheoreticalRtpAreSound() {
        assertEquals(1_000_000, MiniGameEngine.evaluateSlots(
                MiniGameEngine.SlotSymbol.SEVEN,
                MiniGameEngine.SlotSymbol.SEVEN,
                MiniGameEngine.SlotSymbol.SEVEN).multiplierBps());
        assertEquals(17_500, MiniGameEngine.evaluateSlots(
                MiniGameEngine.SlotSymbol.CHERRY,
                MiniGameEngine.SlotSymbol.LEMON,
                MiniGameEngine.SlotSymbol.CHERRY).multiplierBps());
        assertFalse(MiniGameEngine.evaluateSlots(
                MiniGameEngine.SlotSymbol.CHERRY,
                MiniGameEngine.SlotSymbol.LEMON,
                MiniGameEngine.SlotSymbol.BELL).won());

        // Exact RTP over all 100^3 symbol draws
        double[] prob = {0.30, 0.24, 0.18, 0.14, 0.09, 0.05};
        MiniGameEngine.SlotSymbol[] syms = MiniGameEngine.SlotSymbol.values();
        double rtp = 0.0;
        for (int i = 0; i < syms.length; i++) {
            for (int j = 0; j < syms.length; j++) {
                for (int k = 0; k < syms.length; k++) {
                    MiniGameEngine.SlotsEvaluation eval = MiniGameEngine.evaluateSlots(syms[i], syms[j], syms[k]);
                    rtp += prob[i] * prob[j] * prob[k] * (eval.multiplierBps() / 10_000.0);
                }
            }
        }
        assertTrue(rtp > 0.92 && rtp < 0.97, "Expected RTP in (0.92, 0.97), got " + rtp);

        // Deterministic triple-seven draw
        MiniGameEngine jackpotEngine = new MiniGameEngine(bound -> 99);
        MiniGameEngine.GameOutcome jackpot = jackpotEngine.playSlots(100);
        assertTrue(jackpot.won());
        assertEquals("TRIPLE_SEVEN", jackpot.outcomeCode());
        assertEquals(10_000, jackpot.payoutMinor());
    }
}
