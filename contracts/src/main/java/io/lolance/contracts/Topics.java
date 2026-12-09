package io.lolance.contracts;

public final class Topics {
    private Topics() {}

    public static final String MEMES = "memes";
    public static final String HYPE = "hype";
    public static final String TRADES = "trades";
    public static final String ORDERS = "orders";
    public static final String NEWS = "news";
    public static final String PLAYERS = "players";

    public static String dlt(String topic) {
        return topic + ".DLT";
    }
}
