package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §64.10 (1.5.37) trigger pins: the discovery throttle. One scan
 * per player per chunk per day; walking into new ground re-arms;
 * a new day re-arms; the daily village watermark is never an
 * input (the fix: discovery fires on a day whose daily beat has
 * already run, because the beat is not consulted at all).
 */
class VillageDiscoveryMathTest {

    private static final String A = VillageDiscoveryMath.chunkKey("world", 3, -7);
    private static final String B = VillageDiscoveryMath.chunkKey("world", 4, -7);

    @Test void chunkKeyDistinguishesWorldAndCoords() {
        assertNotEquals(A, B);
        assertNotEquals(A, VillageDiscoveryMath.chunkKey("world_nether", 3, -7));
        assertNotEquals(A, VillageDiscoveryMath.chunkKey("world", 3, -8));
        assertEquals(A, VillageDiscoveryMath.chunkKey("world", 3, -7)); // stable
        assertEquals(":3:-7", VillageDiscoveryMath.chunkKey(null, 3, -7)); // null world never crashes
    }

    @Test void chunkChangedOnlyAcrossBoundaries() {
        assertFalse(VillageDiscoveryMath.chunkChanged(3, -7, 3, -7));
        assertTrue(VillageDiscoveryMath.chunkChanged(3, -7, 4, -7));
        assertTrue(VillageDiscoveryMath.chunkChanged(3, -7, 3, -6));
        assertTrue(VillageDiscoveryMath.chunkChanged(-1, 0, 0, 0)); // negative-coord crossing counts
    }

    @Test void firstScanAlwaysRuns() {
        // No mark at all (a player at join, before any scan): scan.
        assertTrue(VillageDiscoveryMath.shouldScan(null, -1, A, 5));
    }

    @Test void sameChunkSameDayIsThrottled() {
        // Repeat triggers in the same chunk on the same day register nothing twice —
        // the scan does not even run again.
        assertFalse(VillageDiscoveryMath.shouldScan(A, 5, A, 5));
    }

    @Test void enteringANewChunkRearms() {
        // The walk-in: crossing into a chunk not yet scanned today scans it.
        assertTrue(VillageDiscoveryMath.shouldScan(A, 5, B, 5));
    }

    @Test void aNewDayRearmsTheSameChunk() {
        assertTrue(VillageDiscoveryMath.shouldScan(A, 5, A, 6));
    }

    @Test void nullKeyNeverScans() {
        assertFalse(VillageDiscoveryMath.shouldScan(null, -1, null, 5));
        assertFalse(VillageDiscoveryMath.shouldScan(A, 5, null, 6));
    }
}
