package io.lolance.marketdata;

import java.util.regex.Pattern;

public final class TickerFormat {
    public static final int MAX_LENGTH = 16;
    private static final Pattern TICKER = Pattern.compile("[A-Z0-9][A-Z0-9-]{1,15}");

    private TickerFormat() {}

    /** Checks whether a ticker conforms to the market API and event contract. */
    public static boolean isValid(String ticker) {
        return TICKER.matcher(ticker).matches();
    }
}
