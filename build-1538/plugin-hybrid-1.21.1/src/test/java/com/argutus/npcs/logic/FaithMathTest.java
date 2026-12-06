package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FaithMathTest {

    @Test void compositionBands() {
        assertEquals(FaithMath.FaithComposition.HOLY_STATE, FaithMath.composition(92));
        assertEquals(FaithMath.FaithComposition.DOMINANT, FaithMath.composition(80));
        assertEquals(FaithMath.FaithComposition.MIXED, FaithMath.composition(55));
        assertEquals(FaithMath.FaithComposition.FREE_FAITH, FaithMath.composition(35));
        assertEquals(1.0, FaithMath.synergyMultiplier(FaithMath.FaithComposition.HOLY_STATE), 0.001);
        assertEquals(0.5, FaithMath.synergyMultiplier(FaithMath.FaithComposition.DOMINANT), 0.001);
    }

    @Test void driftCompositionAndPacing() {
        double noPriest = FaithMath.dailyConversion(0.05, false, 0, 0, 1.0);
        double priest = FaithMath.dailyConversion(0.05, true, 0, 0, 1.0);
        assertEquals(noPriest * 2, priest, 0.0001); // priest doubles local conversion
        double full = FaithMath.dailyConversion(0.05, true, 0.02, 0.03, 1.5);
        assertTrue(full > priest);
        assertTrue(FaithMath.withinPacing(0.2));   // %/week scale
        assertFalse(FaithMath.withinPacing(2.0));  // stampedes are out of discipline
    }

    @Test void schismScoring() {
        assertEquals(0, FaithMath.schismScore(5, 20, 1, 1, 1), 0.001); // too small to schism
        double tense = FaithMath.schismScore(30, 20, 0.4, 0.4, 0.4);
        assertTrue(FaithMath.schismEligible(tense, 1.0));
        assertFalse(FaithMath.schismEligible(FaithMath.schismScore(30, 20, 0.1, 0, 0), 1.0));
    }

    @Test void synergyTable() {
        assertTrue(FaithMath.SYNERGIES.contains("MERCHANT_CHURCH"));
        assertTrue(FaithMath.SYNERGIES.contains("DEATH_SANCTIFIED"));
        assertEquals(2.0, FaithMath.charterIncomeMultiplier("oligarchy", Set.of("WEALTH", "SEA"), true), 0.001);
        assertEquals(1.0, FaithMath.charterIncomeMultiplier("oligarchy", Set.of("WAR"), true), 0.001);
        assertEquals(1.0, FaithMath.charterIncomeMultiplier("republic", Set.of("WEALTH"), true), 0.001);
        assertEquals(0.15, FaithMath.foodEfficiencyBonus("collective", Set.of("HARVEST"), true), 0.001);
        assertEquals(0.0, FaithMath.foodEfficiencyBonus("collective", Set.of("HARVEST"), false), 0.001);
        assertTrue(FaithMath.deathSanctified(Set.of("UNDEATH", "DARKNESS"), true, true));
        assertFalse(FaithMath.deathSanctified(Set.of("UNDEATH"), false, true));
    }

    @Test void funeralInteraction() {
        assertEquals(10, FaithMath.funeralCost(10, false, false), 0.001);
        assertEquals(5, FaithMath.funeralCost(10, true, false), 0.001);   // priest discount
        assertEquals(0, FaithMath.funeralCost(10, true, true), 0.001);    // Death Sanctified waives
    }
}
