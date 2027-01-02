package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** {@link SplitMix64} 单元测试。 */
class SplitMix64Test {

    @Test
    void goldenGammaMatchesSplitMix64Constant() {
        assertEquals(0x9E3779B97F4A7C15L, SplitMix64.GOLDEN_GAMMA);
    }

    @Test
    void mixMatchesKnownStaffordVariant13Vectors() {
        assertEquals(0L, SplitMix64.mix(0L));
        assertEquals(0x5692161D100B05E5L, SplitMix64.mix(1L));
        assertEquals(0xB4D055FCF2CBBD7BL, SplitMix64.mix(-1L));
        assertEquals(0xE220A8397B1DCDAFL, SplitMix64.mix(SplitMix64.GOLDEN_GAMMA));
        assertEquals(0x25C26EA579CEA98AL, SplitMix64.mix(Long.MIN_VALUE));
        assertEquals(0x5A682AFE7965DEBDL, SplitMix64.mix(Long.MAX_VALUE));
        assertEquals(0xA759EA27D4727622L, SplitMix64.mix(42L));
    }

    @Test
    void mixIsDeterministicAndDiffersForAdjacentInputs() {
        long first = SplitMix64.mix(123456789L);
        assertEquals(first, SplitMix64.mix(123456789L));
        assertNotEquals(first, SplitMix64.mix(123456790L));
    }
}
