package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 health tests: the government health table (Tyler's binding modification), its special cases, drift, work rate. */
class HealthMathTest {

    @Test void governmentTable() {
        var tech = HealthMath.forGovernment("technocracy");
        assertEquals(85, tech.baselineHealth(), 0.001);
        assertEquals(0.9, tech.healthcareQuality(), 0.001);
        assertEquals(0.6, tech.plaguePropensity(), 0.001);
        assertEquals(78, HealthMath.baselineHealth("collective"), 0.001);
        assertEquals(0.8, HealthMath.healthcareQuality("collective"), 0.001);
        assertEquals(76, HealthMath.baselineHealth("fascist"), 0.001);
        assertEquals(0.85, HealthMath.plaguePropensity("fascist"), 0.001);
        assertEquals(74, HealthMath.baselineHealth("republic"), 0.001);
        assertEquals(1.0, HealthMath.plaguePropensity("republic"), 0.001);
        assertEquals(68, HealthMath.baselineHealth("monarchy"), 0.001);
        assertEquals(0.55, HealthMath.healthcareQuality("monarchy"), 0.001);
        assertEquals(55, HealthMath.baselineHealth("feudal"), 0.001);
        assertEquals(1.15, HealthMath.plaguePropensity("feudal"), 0.001);
        assertEquals(50, HealthMath.baselineHealth("warband"), 0.001);
        assertEquals(1.25, HealthMath.plaguePropensity("warband"), 0.001);
        assertEquals(60, HealthMath.baselineHealth("anarchist"), 0.001);
        assertEquals(0.3, HealthMath.healthcareQuality("anarchist"), 0.001);
        // ids are case-insensitive; unknown governments get the middling default row
        assertEquals(85, HealthMath.baselineHealth("TECHNOCRACY"), 0.001);
        assertEquals(65, HealthMath.baselineHealth("unknown"), 0.001);
        assertEquals(65, HealthMath.baselineHealth(null), 0.001);
    }

    @Test void theocracyHealingTenet() {
        assertEquals(0.6, HealthMath.healthcareQuality("theocracy", false), 0.001);
        assertEquals(0.85, HealthMath.healthcareQuality("theocracy", true), 0.001);
        assertEquals(0.9, HealthMath.healthcareQuality("technocracy", true), 0.001); // tenet only lifts theocracy
    }

    @Test void oligarchyPurseStratification() {
        assertEquals(88, HealthMath.effectiveBaseline("oligarchy", 500, 200), 0.001); // rich buy health
        assertEquals(88, HealthMath.effectiveBaseline("oligarchy", 200, 200), 0.001); // at threshold counts
        assertEquals(58, HealthMath.effectiveBaseline("oligarchy", 50, 200), 0.001);  // poor get the floor
        assertEquals(74, HealthMath.effectiveBaseline("republic", 50, 200), 0.001);   // purse ignored elsewhere
    }

    @Test void juntaGuardsAndScholarlyDoctrine() {
        assertEquals(66, HealthMath.baselineFor("junta", false), 0.001);
        assertEquals(76, HealthMath.baselineFor("junta", true), 0.001);  // guards +10
        assertEquals(74, HealthMath.baselineFor("republic", true), 0.001); // no guard bonus elsewhere
        assertEquals(89, HealthMath.baselineFor("technocracy", false, true), 0.001); // scholarly +4
        assertEquals(80, HealthMath.baselineFor("junta", true, true), 0.001);        // guard + scholarly stack
        assertEquals(85, HealthMath.baselineFor("technocracy", false, false), 0.001);
    }

    @Test void driftTowardBaseline() {
        // neutral conditions: target IS the baseline; drift closes the gap monotonically
        double one = HealthMath.drift(40, 80, 0.5, 0, 0, 0, 1);
        assertTrue(one > 40 && one < 80);
        double many = HealthMath.drift(40, 80, 0.5, 0, 0, 0, 100);
        assertTrue(many > 79 && many < 80);
        // and downward toward a lower baseline
        double down = HealthMath.drift(90, 50, 0.5, 0, 0, 0, 100);
        assertTrue(down > 50 && down < 51);
        // zero steps changes nothing
        assertEquals(40, HealthMath.drift(40, 80, 0.5, 0, 0, 0, 0), 0.001);
    }

    @Test void driftDraggedByConditions() {
        // crowded, dangerous, frail, monotonous food: settles well below the government baseline
        double bad = HealthMath.drift(80, 80, 0.0, 1.0, 1.0, 1.0, 200);
        assertTrue(bad < 45 && bad > 35); // target 40
        // rich food variety lifts above baseline
        double good = HealthMath.drift(70, 70, 1.0, 0, 0, 0, 200);
        assertTrue(good > 74 && good <= 75); // target 75
        // clamped to the 0..100 band no matter the inputs
        assertTrue(HealthMath.drift(100, 100, 5, -1, 0, 0, 10) <= 100);
        assertTrue(HealthMath.drift(0, 0, 0, 5, 5, 5, 10) >= 0);
    }

    @Test void workRateModifierIsSmall() {
        assertEquals(0.0, HealthMath.workRateModifier(70), 0.001);
        assertEquals(0.10, HealthMath.workRateModifier(100), 0.001); // capped upside
        assertEquals(-0.15, HealthMath.workRateModifier(0), 0.001); // capped downside
        assertEquals(-0.15, HealthMath.workRateModifier(55), 0.001);
        assertEquals(0.05, HealthMath.workRateModifier(75), 0.001);
    }
}
