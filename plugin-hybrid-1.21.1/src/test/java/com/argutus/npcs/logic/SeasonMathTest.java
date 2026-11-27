package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 seasons tests. The headline invariant: seasons ship DISABLED — every multiplier is exactly 1.0 with the flag off. */
class SeasonMathTest {

    @Test void seasonRotation() {
        assertEquals(SeasonMath.Season.SPRING, SeasonMath.seasonForDay(0, 10));
        assertEquals(SeasonMath.Season.SPRING, SeasonMath.seasonForDay(9, 10));
        assertEquals(SeasonMath.Season.SUMMER, SeasonMath.seasonForDay(10, 10));
        assertEquals(SeasonMath.Season.AUTUMN, SeasonMath.seasonForDay(25, 10));
        assertEquals(SeasonMath.Season.WINTER, SeasonMath.seasonForDay(39, 10));
        assertEquals(SeasonMath.Season.SPRING, SeasonMath.seasonForDay(40, 10)); // year wraps
        assertEquals(SeasonMath.Season.WINTER, SeasonMath.seasonForDay(-1, 10)); // negative days wrap too
    }

    @Test void disabledFlagForcesNeutrality() {
        // Tyler's invariant: flag off => EXACTLY 1.0 from every multiplier, every season
        for (SeasonMath.Season s : SeasonMath.Season.values()) {
            assertEquals(1.0, SeasonMath.farmingMultiplier(s, false), 0.0);
            assertEquals(1.0, SeasonMath.caravanSpeedMultiplier(s, false), 0.0);
            assertEquals(1.0, SeasonMath.bridgeDangerMultiplier(s, false), 0.0);
            assertEquals(1.0, SeasonMath.bridgeFareCapMultiplier(s, false), 0.0);
            assertEquals(1.0, SeasonMath.undergroundFareDemandMultiplier(s, false), 0.0);
            assertEquals(1.0, SeasonMath.migrationSeasonFactor(s, false), 0.0);
        }
    }

    @Test void farmingBySeason() {
        assertEquals(1.15, SeasonMath.farmingMultiplier(SeasonMath.Season.SPRING, true), 0.001);
        assertEquals(1.0, SeasonMath.farmingMultiplier(SeasonMath.Season.SUMMER, true), 0.001);
        assertEquals(0.9, SeasonMath.farmingMultiplier(SeasonMath.Season.AUTUMN, true), 0.001);
        assertEquals(0.05, SeasonMath.farmingMultiplier(SeasonMath.Season.WINTER, true), 0.001);
    }

    @Test void winterEffects() {
        var w = SeasonMath.Season.WINTER; var s = SeasonMath.Season.SUMMER;
        assertEquals(0.7, SeasonMath.caravanSpeedMultiplier(w, true), 0.001);
        assertEquals(1.0, SeasonMath.caravanSpeedMultiplier(s, true), 0.001);
        assertEquals(0.6, SeasonMath.bridgeDangerMultiplier(w, true), 0.001);   // ice: safer crossings
        assertEquals(0.8, SeasonMath.bridgeFareCapMultiplier(w, true), 0.001); // ice undercuts the premium
        assertEquals(1.25, SeasonMath.undergroundFareDemandMultiplier(w, true), 0.001); // driven underground
        assertEquals(1.0, SeasonMath.bridgeDangerMultiplier(s, true), 0.001);
        assertEquals(1.0, SeasonMath.undergroundFareDemandMultiplier(s, true), 0.001);
    }

    @Test void migrationSeasons() {
        assertEquals(1.3, SeasonMath.migrationSeasonFactor(SeasonMath.Season.SPRING, true), 0.001);
        assertEquals(0.6, SeasonMath.migrationSeasonFactor(SeasonMath.Season.WINTER, true), 0.001);
        assertEquals(1.0, SeasonMath.migrationSeasonFactor(SeasonMath.Season.AUTUMN, true), 0.001);
    }

    @Test void foodWarnings() {
        assertTrue(SeasonMath.foodRunsOutBeforeWinter(20, 30));
        assertFalse(SeasonMath.foodRunsOutBeforeWinter(30, 30));
        assertEquals(10, SeasonMath.foodShortfallDays(20, 30));
        assertEquals(0, SeasonMath.foodShortfallDays(45, 30));
        assertTrue(SeasonMath.foodCritical(7, 7));
        assertFalse(SeasonMath.foodCritical(8, 7));
    }
}
