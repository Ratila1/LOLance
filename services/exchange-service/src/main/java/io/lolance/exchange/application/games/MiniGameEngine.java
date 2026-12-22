package io.lolance.exchange.application.games;

import io.lolance.exchange.api.error.ApiException;
import org.springframework.http.HttpStatus;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * Pure server-side mini-game math and outcome generator using a CSPRNG by default.
 * All payout multipliers are expressed in basis points (10_000 bps = 1.00x).
 */
public final class MiniGameEngine {
    public static final int BPS_BASE = 10_000;

    public static final int ROULETTE_RED_BLACK_MULTIPLIER_BPS = 20_000; // 2.00x
    public static final int ROULETTE_GREEN_MULTIPLIER_BPS = 360_000;    // 36.00x
    public static final int UPGRADER_RTP_BPS = 9_600;                   // 96.00%
    public static final int UPGRADER_MIN_MULTIPLIER_BPS = 12_000;       // 1.20x
    public static final int UPGRADER_MAX_MULTIPLIER_BPS = 100_000;      // 10.00x
    public static final int SLOTS_MAX_MULTIPLIER_BPS = 1_000_000;       // 100.00x

    private static final Set<Integer> RED_NUMBERS = Set.of(
            1, 3, 5, 7, 9, 12, 14, 16, 18,
            19, 21, 23, 25, 27, 30, 32, 34, 36
    );

    private static final int ROULETTE_SLOTS = 37;
    private static final int SLOTS_WEIGHT_TOTAL = 100;

    private final IntUnaryOperator nextInt;

    public MiniGameEngine() {
        SecureRandom random = new SecureRandom();
        this.nextInt = random::nextInt;
    }

    public MiniGameEngine(IntUnaryOperator nextInt) {
        this.nextInt = nextInt;
    }

    public static RouletteColor parseRouletteColor(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", "Roulette color is required");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "RED" -> RouletteColor.RED;
            case "BLACK" -> RouletteColor.BLACK;
            case "GREEN" -> RouletteColor.GREEN;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "color must be RED, BLACK or GREEN");
        };
    }

    public static RouletteColor colorOfNumber(int number) {
        if (number == 0) {
            return RouletteColor.GREEN;
        }
        return RED_NUMBERS.contains(number) ? RouletteColor.RED : RouletteColor.BLACK;
    }

    public static int rouletteMultiplierBps(RouletteColor color) {
        return color == RouletteColor.GREEN ? ROULETTE_GREEN_MULTIPLIER_BPS : ROULETTE_RED_BLACK_MULTIPLIER_BPS;
    }

    public static int upgraderWinChanceBps(int targetMultiplierBps) {
        if (targetMultiplierBps < UPGRADER_MIN_MULTIPLIER_BPS || targetMultiplierBps > UPGRADER_MAX_MULTIPLIER_BPS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION",
                    "targetMultiplierBps must be between 12000 and 100000");
        }
        int raw = (int) (((long) UPGRADER_RTP_BPS * BPS_BASE) / targetMultiplierBps);
        return Math.max(100, Math.min(8_000, raw));
    }

    public static long computePayoutMinor(long stakeMinor, int multiplierBps) {
        if (multiplierBps <= 0 || stakeMinor <= 0) {
            return 0L;
        }
        try {
            return Math.multiplyExact(stakeMinor, multiplierBps) / BPS_BASE;
        } catch (ArithmeticException e) {
            // Safe overflow-free fallback via BigInteger
            return java.math.BigInteger.valueOf(stakeMinor)
                    .multiply(java.math.BigInteger.valueOf(multiplierBps))
                    .divide(java.math.BigInteger.valueOf(BPS_BASE))
                    .longValueExact();
        }
    }

    public GameOutcome playRoulette(long stakeMinor, RouletteColor selection) {
        int rolledNumber = drawBound(ROULETTE_SLOTS);
        RouletteColor rolledColor = colorOfNumber(rolledNumber);
        boolean won = rolledColor == selection;
        int multiplierBps = won ? rouletteMultiplierBps(selection) : 0;
        long payoutMinor = won ? computePayoutMinor(stakeMinor, multiplierBps) : 0L;
        return new GameOutcome(
                won,
                multiplierBps,
                payoutMinor,
                rolledColor.name() + ":" + rolledNumber,
                "number=" + rolledNumber + ";color=" + rolledColor.name()
        );
    }

    public GameOutcome playUpgrader(long stakeMinor, int targetMultiplierBps) {
        int winChanceBps = upgraderWinChanceBps(targetMultiplierBps);
        int rollBps = drawBound(BPS_BASE);
        boolean won = rollBps < winChanceBps;
        int multiplierBps = won ? targetMultiplierBps : 0;
        long payoutMinor = won ? computePayoutMinor(stakeMinor, multiplierBps) : 0L;
        return new GameOutcome(
                won,
                multiplierBps,
                payoutMinor,
                (won ? "WIN:" : "LOSS:") + rollBps,
                "winChanceBps=" + winChanceBps + ";rollBps=" + rollBps + ";targetBps=" + targetMultiplierBps
        );
    }

    public GameOutcome playSlots(long stakeMinor) {
        SlotSymbol s1 = drawSlotSymbol();
        SlotSymbol s2 = drawSlotSymbol();
        SlotSymbol s3 = drawSlotSymbol();

        SlotsEvaluation eval = evaluateSlots(s1, s2, s3);
        long payoutMinor = eval.won() ? computePayoutMinor(stakeMinor, eval.multiplierBps()) : 0L;
        String detail = "reels=" + s1.name() + "," + s2.name() + "," + s3.name() + ";combo=" + eval.comboCode();
        return new GameOutcome(
                eval.won(),
                eval.multiplierBps(),
                payoutMinor,
                eval.comboCode(),
                detail
        );
    }

    public static SlotsEvaluation evaluateSlots(SlotSymbol s1, SlotSymbol s2, SlotSymbol s3) {
        if (s1 == s2 && s2 == s3) {
            return switch (s1) {
                case SEVEN -> new SlotsEvaluation(true, 1_000_000, "TRIPLE_SEVEN");
                case DIAMOND -> new SlotsEvaluation(true, 400_000, "TRIPLE_DIAMOND");
                case STAR -> new SlotsEvaluation(true, 200_000, "TRIPLE_STAR");
                case BELL -> new SlotsEvaluation(true, 120_000, "TRIPLE_BELL");
                case LEMON -> new SlotsEvaluation(true, 80_000, "TRIPLE_LEMON");
                case CHERRY -> new SlotsEvaluation(true, 60_000, "TRIPLE_CHERRY");
            };
        }
        int sevens = count(SlotSymbol.SEVEN, s1, s2, s3);
        if (sevens == 2) {
            return new SlotsEvaluation(true, 50_000, "PAIR_SEVEN");
        }
        int diamonds = count(SlotSymbol.DIAMOND, s1, s2, s3);
        if (diamonds == 2) {
            return new SlotsEvaluation(true, 30_000, "PAIR_DIAMOND");
        }
        int cherries = count(SlotSymbol.CHERRY, s1, s2, s3);
        if (cherries == 2) {
            return new SlotsEvaluation(true, 17_500, "PAIR_CHERRY");
        }
        int stars = count(SlotSymbol.STAR, s1, s2, s3);
        if (stars == 2) {
            return new SlotsEvaluation(true, 15_000, "PAIR_STAR");
        }
        return new SlotsEvaluation(false, 0, "NO_MATCH");
    }

    private static int count(SlotSymbol target, SlotSymbol s1, SlotSymbol s2, SlotSymbol s3) {
        int c = 0;
        if (s1 == target) c++;
        if (s2 == target) c++;
        if (s3 == target) c++;
        return c;
    }

    private SlotSymbol drawSlotSymbol() {
        int r = drawBound(SLOTS_WEIGHT_TOTAL);
        if (r < 30) return SlotSymbol.CHERRY;
        if (r < 54) return SlotSymbol.LEMON;
        if (r < 72) return SlotSymbol.BELL;
        if (r < 86) return SlotSymbol.STAR;
        if (r < 95) return SlotSymbol.DIAMOND;
        return SlotSymbol.SEVEN;
    }

    private int drawBound(int bound) {
        int value = nextInt.applyAsInt(bound);
        if (value < 0 || value >= bound) {
            return Math.floorMod(value, bound);
        }
        return value;
    }

    public enum RouletteColor {
        RED,
        BLACK,
        GREEN
    }

    public enum SlotSymbol {
        CHERRY,
        LEMON,
        BELL,
        STAR,
        DIAMOND,
        SEVEN
    }

    public record SlotsEvaluation(boolean won, int multiplierBps, String comboCode) {
    }

    public record GameOutcome(
            boolean won,
            int multiplierBps,
            long payoutMinor,
            String outcomeCode,
            String outcomeDetail
    ) {
    }
}
