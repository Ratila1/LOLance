package com.lolance.memeservice.service.impl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PhashUtilsTest {

    @Test
    void computesHammingDistanceFor64BitHexHashes() {
        assertThat(PhashUtils.hammingDistance("ffffffffffffffff", "ffffffffffffffff")).isZero();
        assertThat(PhashUtils.hammingDistance("0xFF", "fe")).isEqualTo(1);
        assertThat(PhashUtils.hammingDistance("0000000000000000", "00000000000000ff")).isEqualTo(8);
        assertThat(PhashUtils.hammingDistance("0000000000000000", "00000000000001ff")).isEqualTo(9);
    }

    @Test
    void fallsBackToExactMatchForMalformedOrOversizedHashes() {
        assertThat(PhashUtils.hammingDistance("not-hex", "not-hex")).isZero();
        assertThat(PhashUtils.hammingDistance("not-hex", "other")).isEqualTo(Integer.MAX_VALUE);
        assertThat(PhashUtils.hammingDistance("0123456789abcdef0", "0123456789abcdef1")).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void appliesThresholdProperly() {
        assertThat(PhashUtils.isDuplicate("0000000000000000", "00000000000000ff", 8)).isTrue();
        assertThat(PhashUtils.isDuplicate("0000000000000000", "00000000000001ff", 8)).isFalse();
        assertThat(PhashUtils.isDuplicate("", "0000000000000000", 8)).isFalse();
    }
}
