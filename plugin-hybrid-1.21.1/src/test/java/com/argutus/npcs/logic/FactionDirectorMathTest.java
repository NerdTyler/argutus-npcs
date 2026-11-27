package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.FactionDirectorMath.*;

class FactionDirectorMathTest {

    @Test void neverListIsAbsolute() {
        for (Mandate m : Mandate.values()) {
            assertFalse(mandateAllows(m, Action.DECLARE_WAR));
            assertFalse(mandateAllows(m, Action.NATIONALIZE));
            assertFalse(mandateAllows(m, Action.CHANGE_GOVERNMENT));
            assertFalse(mandateAllows(m, Action.DISMISS_NPC));
        }
        assertFalse(npcFactionAllowed(Action.DECLARE_WAR));
        assertTrue(npcFactionAllowed(Action.HIRE_CITIZENS));
    }

    @Test void mandateMatrix() {
        assertFalse(mandateAllows(Mandate.OFF, Action.PROPOSE));
        assertTrue(mandateAllows(Mandate.ADVISOR, Action.PROPOSE));
        assertFalse(mandateAllows(Mandate.ADVISOR, Action.PAY_WAGES));
        assertTrue(mandateAllows(Mandate.STEWARD, Action.PAY_WAGES));
        assertTrue(mandateAllows(Mandate.STEWARD, Action.MAINTAIN_ROADS));
        assertTrue(mandateAllows(Mandate.STEWARD, Action.APPROVE_REQUEST));
        assertFalse(mandateAllows(Mandate.STEWARD, Action.HIRE_CITIZENS));
        assertTrue(mandateAllows(Mandate.VICEROY, Action.HIRE_CITIZENS));
        assertTrue(mandateAllows(Mandate.VICEROY, Action.QUEUE_BUILDING));
    }

    @Test void foundingGates() {
        assertTrue(foundingAllowed(Mandate.VICEROY, false));
        assertTrue(foundingAllowed(Mandate.ADVISOR, true));  // one-click approval of a proposal
        assertFalse(foundingAllowed(Mandate.STEWARD, false));
        assertTrue(governmentFoundsStateCompanies("fascist"));
        assertTrue(governmentFoundsStateCompanies("collective"));
        assertTrue(governmentFoundsStateCompanies("theocracy"));
        assertFalse(governmentFoundsStateCompanies("republic"));  // charters instead
        assertFalse(governmentFoundsStateCompanies("oligarchy"));
        assertFalse(governmentFoundsStateCompanies("anarchist"));
        assertEquals(Mandate.STEWARD, mandateCap("anarchist"));
        assertEquals(Mandate.VICEROY, mandateCap("monarchy"));
    }

    @Test void budgetCaps() {
        assertTrue(withinBudget(50, 100, 100, 500));
        assertFalse(withinBudget(150, 100, 100, 500));  // action cap
        assertFalse(withinBudget(50, 480, 100, 500));   // daily cap
        assertTrue(withinBudget(50, 450, 100, 500));
    }

    @Test void handicapBlock() {
        var h = Handicap.defaults(20);
        assertEquals(15, h.citizenCap());
        assertEquals(10, npcClaimCap(30, h)); // ~1/3 of player cap
        assertEquals(70, handicappedProgress(100, h), 0.001);
        assertEquals(0.25, effectiveBidDiscount(0.15, h), 0.001); // 15% NPC-company + 10% faction handicap
        assertTrue(expansionDay(6, h));
        assertFalse(expansionDay(7, h));
        assertFalse(offensiveActionAllowed(true, false));  // no offensive war on player factions
        assertTrue(offensiveActionAllowed(true, true));    // defense always
        assertTrue(offensiveActionAllowed(false, false));  // NPC vs NPC allowed
    }

    @Test void graduationLift() {
        double third = 1.0 / 3.0;
        assertEquals(third, liftedClaimFraction(third, 0.05, 0), 0.001);
        assertTrue(liftedClaimFraction(third, 0.05, 7) > third);
        assertEquals(1.0, liftedClaimFraction(third, 0.05, 100), 0.001); // fully lifted, capped
    }
}
