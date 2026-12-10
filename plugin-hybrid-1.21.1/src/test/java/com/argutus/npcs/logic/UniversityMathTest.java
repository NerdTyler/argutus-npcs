package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** §91.3 universities pure math (1.5.54). */
class UniversityMathTest {
    @Test void kindByGovernment() {
        assertEquals("technocratic institute", UniversityMath.universityKind("technocracy"));
        assertEquals("seminary", UniversityMath.universityKind("theocracy"));
        assertEquals("state academy", UniversityMath.universityKind("fascist"));
        assertEquals("independent university", UniversityMath.universityKind("republic"));
        assertEquals("endowed university", UniversityMath.universityKind("oligarchy"));
        assertEquals("workers' education", UniversityMath.universityKind("collective"));
    }
    @Test void leaningIncubates() {
        assertEquals("fascist", UniversityMath.facultyLeaning("fascist")); // loyalty curriculum
        assertEquals("technocracy", UniversityMath.facultyLeaning("technocracy"));
        assertEquals("anarchist", UniversityMath.facultyLeaning("warband"));
    }
    @Test void fundingByType() {
        assertTrue(UniversityMath.stateGrant("technocracy", 10, 5, 10000)
                > UniversityMath.stateGrant("republic", 10, 5, 10000));
        assertEquals(0, UniversityMath.stateGrant("anarchist", 10, 5, 10000), 0.001);
        assertEquals(100, UniversityMath.stateGrant("technocracy", 1000, 5, 100), 0.001); // cap
    }
    @Test void studentGain() {
        assertTrue(UniversityMath.studentGain("technocracy", 0.8, 1.0)
                > UniversityMath.studentGain("fascist", 0.8, 1.0));
        assertTrue(UniversityMath.studentGain("republic", 1.0, 1.0)
                > UniversityMath.studentGain("republic", 0.0, 1.0));
    }
    @Test void researchOutputs() {
        double r = UniversityMath.researchOutput(20, 1.0, 5000);
        assertEquals(1.0, r, 0.001);
        assertTrue(UniversityMath.researchOutput(0, 0, 0) < 0.1);
        assertEquals(r, UniversityMath.auditQuality(r), 0.001);
        assertTrue(UniversityMath.pressCredibilityTick(r) > 0);
        assertTrue(UniversityMath.pressCredibilityTick(r) <= 0.01);
    }
    @Test void incubationDriftCapped() {
        assertEquals(0, UniversityMath.incubationDrift(10, 0, 0.3), 0.001);
        assertTrue(UniversityMath.incubationDrift(10, 20, 0.3) <= 0.3);
        assertTrue(UniversityMath.incubationDrift(10, 20, 0.3)
                > UniversityMath.incubationDrift(2, 20, 0.3));
    }
    @Test void campusUnrest() {
        assertEquals(0, UniversityMath.unrestChance(2, 1.0, "republic", "collective"), 0.001);
        assertTrue(UniversityMath.unrestChance(10, 0.8, "republic", "collective")
                > UniversityMath.unrestChance(10, 0.0, "republic", "republic"));
        // Loyalty curriculum suppresses visible unrest.
        assertTrue(UniversityMath.unrestChance(10, 0.8, "fascist", "fascist")
                < UniversityMath.unrestChance(10, 0.8, "republic", "collective"));
    }
    @Test void endowmentShiftsLeaning() {
        assertTrue(UniversityMath.endowmentShiftsLeaning(2000, 2000));
        assertFalse(UniversityMath.endowmentShiftsLeaning(100, 2000));
    }
}
