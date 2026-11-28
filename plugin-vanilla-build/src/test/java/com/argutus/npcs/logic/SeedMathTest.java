package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class SeedMathTest {
    // Audit F-42 regression: a partial seed must NOT complete seeding.
    @Test void oneOfTwoLandedLeavesSeedingIncomplete(){
        assertFalse(SeedMath.allSeedsLanded(1, 2), "1-of-2 landing must keep the seeded flag DOWN so the daily retry lives");
        assertFalse(SeedMath.allSeedsLanded(0, 2));
    }
    @Test void allLandedCompletesSeeding(){
        assertTrue(SeedMath.allSeedsLanded(2, 2));
        assertTrue(SeedMath.allSeedsLanded(3, 2));
    }
    @Test void laterCycleLandsTheSecond(){
        // Simulate the daily-cycle retry: cycle 1 lands 1 of 2 (flag down),
        // cycle 2 lands the missing one (flag may now be set).
        int tracked = 0; boolean seeded = false;
        tracked += 1; seeded = SeedMath.allSeedsLanded(tracked, 2);
        assertFalse(seeded);
        tracked += 1; seeded = SeedMath.allSeedsLanded(tracked, 2);
        assertTrue(seeded, "after the retry lands the second faction, seeding completes");
    }
    @Test void zeroWantedIsComplete(){ assertTrue(SeedMath.allSeedsLanded(0, 0)); }
}
