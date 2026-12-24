package io.github.townyadvanced.flagwar.util;

import org.junit.jupiter.api.Test;

import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkyFlagDetectorTest {
    @Test
    void detectsWideGapBelowDeckEvenWithCentralPillar() {
        int gapBelowDeck = 0x7ff << 3;
        assertTrue(detect((x, z) -> x == 0 && z == 0 ? 0 : gapBelowDeck));
    }

    @Test
    void detectsGapReachingBottomOfScan() {
        assertTrue(detect((x, z) -> 0x7ff << 21));
    }

    @Test
    void shortGapsAtDifferentDepthsDoNotCombine() {
        assertFalse(detect((x, z) -> 0x3ff | (0x3ff << 11) | (0x3ff << 22)));
    }

    @Test
    void enclosedCavernUnderFloorDoesNotQualify() {
        assertFalse(detect((x, z) -> x * x + z * z <= 36 ? 0x7ff << 2 : 0));
    }

    @Test
    void disconnectedRoomsDoNotCombine() {
        assertFalse(detect((x, z) -> x % 4 != 0 ? 0x7ff << 2 : 0));
    }

    @Test
    void gapOffToOneSideDoesNotQualify() {
        assertFalse(detect((x, z) -> x >= 0 ? 0x7ff << 2 : 0));
    }

    private static boolean detect(IntBinaryOperator airLayers) {
        int radius = 8;
        int width = radius * 2 + 1;
        int[] air = new int[width * width];
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                if (x * x + z * z <= radius * radius) {
                    air[(z + radius) * width + x + radius] = airLayers.applyAsInt(x, z);
                }
            }
        }
        return SkyFlagDetector.hasSubstantialGap(air, 32);
    }
}
