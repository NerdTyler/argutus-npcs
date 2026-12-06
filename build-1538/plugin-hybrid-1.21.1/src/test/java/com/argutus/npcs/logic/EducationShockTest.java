package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.Random;
/** Education + shocks invariants (Tyler 2026-11-27). */
class EducationShockTest {
    @Test void schoolingNeedsSchoolAndTeacher() {
        assertEquals(0, EducationMath.dailyGain(false, false, true, 2.0), 0.001);
        assertEquals(0, EducationMath.dailyGain(true, false, false, 2.0), 0.001);
        assertEquals(2.0, EducationMath.dailyGain(true, false, true, 2.0), 0.001);
        assertEquals(1.0, EducationMath.dailyGain(false, true, true, 2.0), 0.001); // temple school half rate
    }
    @Test void educationBonusStaysSmall() {
        assertEquals(0, EducationMath.tierOf(10));
        assertEquals(1, EducationMath.tierOf(30));
        assertEquals(2, EducationMath.tierOf(80));
        assertEquals(0.06, EducationMath.rateBonus(80, 0.03), 0.001); // max +6% — inside the cap discipline
        assertFalse(EducationMath.literacyGate("BROKER", 10));
        assertTrue(EducationMath.literacyGate("BROKER", 30));
        assertTrue(EducationMath.literacyGate("FARMER", 0));
        assertFalse(EducationMath.leadershipEligible(10));
        assertTrue(EducationMath.leadershipEligible(40));
    }
    @Test void shockCapsHold() {
        assertEquals(25, ShockMath.foodLoss(100, 0.9));   // hard cap 25%
        assertEquals(10, ShockMath.foodLoss(100, 0.10));
        assertEquals(0, ShockMath.foodLoss(100, -1));
        assertEquals(1, ShockMath.citizenDeaths(5, 1));   // default cap 1
        assertEquals(0, ShockMath.citizenDeaths(5, 0));
        assertEquals(0.8, ShockMath.responseMitigation(1000, 1000), 0.001);
        assertEquals(0.4, ShockMath.responseMitigation(500, 1000), 0.001);
        var rng = new Random(7);
        int hits = 0;
        for (int i = 0; i < 10_000; i++) if (ShockMath.roll(rng, 0.02) != ShockMath.Shock.NONE) hits++;
        assertTrue(hits > 100 && hits < 320, "2% daily chance over 10k rolls: " + hits); // ~200 expected
    }
}
