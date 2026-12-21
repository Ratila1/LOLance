package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.model.enums.TrendPhase;

/**
 * Shared virality scoring constants and calculations used by both synchronous and buffered reaction paths.
 */
final class ViralityFormula {

    static final double VIEW_WEIGHT = 0.001;
    static final double LIKE_WEIGHT = 0.02;
    static final double REPOST_WEIGHT = 0.05;
    static final double MAX_BOOST = 2.5;
    static final double MAX_SCORE = 99.9;
    static final double PEAK_THRESHOLD = 82.0;
    static final double MAX_FORECAST_BOOST = 6.0;

    private ViralityFormula() {
    }

    static double rawBoost(long views, long likes, long reposts) {
        return likes * LIKE_WEIGHT + reposts * REPOST_WEIGHT + views * VIEW_WEIGHT;
    }

    static double effectiveBoost(double prevScore, double rawBoost) {
        return Math.min(MAX_BOOST, rawBoost * Math.max(0.0, 100.0 - prevScore) / 100.0);
    }

    static double nextScore(double prevScore, double effectiveBoost) {
        return Math.min(MAX_SCORE, round2(prevScore + effectiveBoost));
    }

    static double forecastScore(double nextScore, double effectiveBoost) {
        return Math.min(MAX_SCORE, round2(nextScore + Math.min(MAX_FORECAST_BOOST, effectiveBoost * 2.0)));
    }

    static double bufferedForecastBoost(double rawBoost) {
        return Math.min(MAX_FORECAST_BOOST, rawBoost * 1.5);
    }

    static TrendPhase nextPhase(double nextScore) {
        return nextScore > PEAK_THRESHOLD ? TrendPhase.PEAK : TrendPhase.RISING;
    }

    static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
