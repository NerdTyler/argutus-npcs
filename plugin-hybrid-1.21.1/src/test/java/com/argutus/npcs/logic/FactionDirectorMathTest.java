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

    @Test void autoPlotPlanGates() {
        // §25.7 amendment: VICEROY + opt-in + budget — every leg is required.
        assertTrue(autoPlotAllowed(Mandate.VICEROY, true, 0, 0, 250, 500));
        assertTrue(autoPlanAllowed(Mandate.VICEROY, true, 0, 0, 250, 500));
        // Toggles OFF = no auto actions, even at VICEROY.
        assertFalse(autoPlotAllowed(Mandate.VICEROY, false, 0, 0, 250, 500));
        assertFalse(autoPlanAllowed(Mandate.VICEROY, false, 0, 0, 250, 500));
        // Below VICEROY the toggles are ignored entirely.
        for (Mandate m : new Mandate[]{Mandate.OFF, Mandate.ADVISOR, Mandate.STEWARD}) {
            assertFalse(autoPlotAllowed(m, true, 0, 0, 250, 500));
            assertFalse(autoPlanAllowed(m, true, 0, 0, 250, 500));
        }
        // Budget caps still bind auto actions: per-action cap and daily cap.
        assertFalse(autoPlanAllowed(Mandate.VICEROY, true, 300, 0, 250, 500));
        assertFalse(autoPlotAllowed(Mandate.VICEROY, true, 50, 480, 250, 500));
        assertTrue(autoPlanAllowed(Mandate.VICEROY, true, 50, 450, 250, 500));
        // The NEVER list is untouched by the amendment.
        for (Mandate m : Mandate.values()) assertFalse(mandateAllows(m, Action.DECLARE_WAR));
    }

    @Test void autoChestGate() {
        // §25.7 amendment extension: same shape as auto-plot/auto-plan — VICEROY + opt-in + budget.
        assertTrue(autoChestAllowed(Mandate.VICEROY, true, 0, 0, 250, 500));
        // Toggle OFF = no auto-designation, even at VICEROY.
        assertFalse(autoChestAllowed(Mandate.VICEROY, false, 0, 0, 250, 500));
        // Below VICEROY the toggle is ignored entirely (STEWARD and below: never).
        for (Mandate m : new Mandate[]{Mandate.OFF, Mandate.ADVISOR, Mandate.STEWARD}) {
            assertFalse(autoChestAllowed(m, true, 0, 0, 250, 500));
            assertFalse(mandateAllows(m, Action.AUTO_CHEST));
        }
        assertTrue(mandateAllows(Mandate.VICEROY, Action.AUTO_CHEST));
        // Budget caps bind: per-action cap and daily cap.
        assertFalse(autoChestAllowed(Mandate.VICEROY, true, 300, 0, 250, 500));
        assertFalse(autoChestAllowed(Mandate.VICEROY, true, 50, 480, 250, 500));
        assertTrue(autoChestAllowed(Mandate.VICEROY, true, 50, 450, 250, 500));
        // AUTO_CHEST is not a NEVER action, and the NEVER list is untouched by the extension.
        assertFalse(neverAllowed(Action.AUTO_CHEST));
        for (Mandate m : Mandate.values()) assertFalse(mandateAllows(m, Action.DISMISS_NPC));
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
