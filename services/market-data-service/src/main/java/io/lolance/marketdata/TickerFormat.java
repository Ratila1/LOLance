package io.lolance.marketdata;

import java.util.regex.Pattern;

public final class TickerFormat {
    private static final Pattern TICKER = Pattern.compile("[A-Z0-9]{2,8}");

    private TickerFormat() {}

    /** Checks whether a ticker conforms to the market API and event contract. */
    public static boolean isValid(String ticker) {
        return TICKER.matcher(ticker).matches();
    }
}
