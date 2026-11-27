package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 plague tests: seeding, spread, care outcomes, quarantine, care costs. */
class PlagueMathTest {

    @Test void seedingScalesWithVectorsCrowdingAndGovernment() {
        double quiet = PlagueMath.seedProbability(0.02, 0, 0.0, 1.0);
        double busy = PlagueMath.seedProbability(0.02, 4, 1.0, 1.0);
        assertTrue(busy > quiet);
        // a low-propensity government (technocracy 0.6) seeds less than a high one (warband 1.25)
        assertTrue(PlagueMath.seedProbability(0.02, 2, 0.5, HealthMath.plaguePropensity("technocracy"))
                < PlagueMath.seedProbability(0.02, 2, 0.5, HealthMath.plaguePropensity("warband")));
        assertTrue(PlagueMath.seedChance(0.5, 4, 1.0, 1.25, 0.10));
        assertFalse(PlagueMath.seedChance(0.001, 0, 0.0, 0.6, 0.99));
        assertTrue(PlagueMath.seedProbability(10, 100, 1.0, 2.0) <= 0.95); // probability stays sane
    }

    @Test void spreadDaily() {
        assertEquals(4, PlagueMath.spreadDaily(10, 100, 1.0, 0.0)); // crowded, no sanitation
        assertEquals(0, PlagueMath.spreadDaily(10, 100, 1.0, 1.0)); // full sanitation strangles spread
        assertEquals(0, PlagueMath.spreadDaily(0, 100, 1.0, 0.0));  // nobody sick, nothing spreads
        assertEquals(0, PlagueMath.spreadDaily(10, 0, 1.0, 0.0));   // empty town
        assertTrue(PlagueMath.spreadDaily(10, 100, 1.0, 0.0) > PlagueMath.spreadDaily(10, 100, 0.0, 0.0));
        assertTrue(PlagueMath.spreadDaily(90, 100, 1.0, 0.0) <= 10); // never more than the susceptible
    }

    @Test void dailyOutcomesUnderCare() {
        var worst = PlagueMath.dailyOutcome(0.0, 0.0, 0.0);
        assertEquals(0.03, worst.mortalityPerDay(), 0.001); // worst case capped at 3%/day
        var best = PlagueMath.dailyOutcome(1.0, 1.0, 0.0);
        assertEquals(0.001, best.mortalityPerDay(), 0.0005); // ≈0.1%/day with quality care + healers
        assertTrue(PlagueMath.dailyOutcome(0.9, 1.0, 0.0).recoveryPerDay()
                > PlagueMath.dailyOutcome(0.3, 0.0, 0.0).recoveryPerDay());
        assertTrue(PlagueMath.dailyOutcome(0.5, 0.0, 1.0).mortalityPerDay()
                < PlagueMath.dailyOutcome(0.5, 0.0, 0.0).mortalityPerDay()); // priests comfort
        assertTrue(PlagueMath.dailyOutcome(1.0, 1.0, 1.0).mortalityPerDay() <= 0.03);
    }

    @Test void quarantineAndCareCosts() {
        assertEquals(0.25, PlagueMath.quarantineSpreadMultiplier(), 0.001);
        assertEquals(20.0, PlagueMath.careCostPerDay(10, 2.0), 0.001);
        assertEquals(20.0, PlagueMath.careCostPerDay(10, PlagueMath.DEFAULT_CARE_COST_PER_SICK_PER_DAY), 0.001);
        assertEquals(0.0, PlagueMath.careCostPerDay(0, 2.0), 0.001);
    }
}
