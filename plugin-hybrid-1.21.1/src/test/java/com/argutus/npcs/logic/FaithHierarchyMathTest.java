package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FaithHierarchyMathTest {

    @Test void exclusivesBelongToTheocracyAlone() {
        assertTrue(FaithHierarchyMath.freeFoundingExclusive("theocracy"));
        assertFalse(FaithHierarchyMath.freeFoundingExclusive("fascist"));
        assertFalse(FaithHierarchyMath.freeFoundingExclusive("monarchy"));
        assertTrue(FaithHierarchyMath.faithCanConstrainRuler("theocracy"));
        assertFalse(FaithHierarchyMath.faithCanConstrainRuler("fascist")); // the state is never bound
    }

    @Test void tenetConflictOutcomesDifferByHierarchy() {
        assertEquals(FaithHierarchyMath.TenetConflictOutcome.CENSURE,
                FaithHierarchyMath.tenetConflictOutcome("theocracy"));   // the god outranks the leader
        assertEquals(FaithHierarchyMath.TenetConflictOutcome.SCHISM_ROLL,
                FaithHierarchyMath.tenetConflictOutcome("fascist"));     // reinterpreted; believers may split
        assertEquals(FaithHierarchyMath.TenetConflictOutcome.FRICTION_ONLY,
                FaithHierarchyMath.tenetConflictOutcome("republic"));
    }

    @Test void fascistSwitchingIsEasierAndSynergyHalved() {
        assertEquals(14, FaithHierarchyMath.switchCooldownDays("fascist", 30, 14));
        assertEquals(30, FaithHierarchyMath.switchCooldownDays("theocracy", 30, 14));
        assertEquals(30, FaithHierarchyMath.switchCooldownDays("monarchy", 30, 14));
        assertEquals(1.0, FaithHierarchyMath.stateFaithSynergyFactor("theocracy"), 0.001);
        assertEquals(0.5, FaithHierarchyMath.stateFaithSynergyFactor("fascist"), 0.001); // ministry office, not a seat of power
    }

    @Test void holyWarAuthority() {
        assertEquals(FaithHierarchyMath.HolyWarAuthority.FAITH, FaithHierarchyMath.holyWarAuthority("theocracy", true));
        assertEquals(FaithHierarchyMath.HolyWarAuthority.STATE_ONLY, FaithHierarchyMath.holyWarAuthority("fascist", true));
        assertEquals(FaithHierarchyMath.HolyWarAuthority.NONE, FaithHierarchyMath.holyWarAuthority("theocracy", false));
    }

    @Test void cultOfTheState() {
        assertTrue(FaithHierarchyMath.canFormStateCult("fascist"));
        assertFalse(FaithHierarchyMath.canFormStateCult("theocracy"));
        // dies with the regime
        assertTrue(FaithHierarchyMath.cultCollapses(true, "fascist", "republic", false));
        assertTrue(FaithHierarchyMath.cultCollapses(true, "fascist", "fascist", true)); // successful coup
        assertFalse(FaithHierarchyMath.cultCollapses(true, "fascist", "fascist", false));
        assertFalse(FaithHierarchyMath.cultCollapses(false, "fascist", "republic", false));
        // theocracies hunt cult-states cheapest
        assertTrue(FaithHierarchyMath.holyWarCostFactorVsCultState("theocracy")
                < FaithHierarchyMath.holyWarCostFactorVsCultState("monarchy"));
    }
}
