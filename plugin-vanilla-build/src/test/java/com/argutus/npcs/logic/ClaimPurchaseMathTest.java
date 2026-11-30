package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §54 VICEROY outright claim purchases: the mandate verdict, the
 * tiered cost mirror of Factions' ClaimCost (prices are read live
 * from Factions' config at runtime — these are the DEFAULT tier
 * prices), and the spend gate (budget caps + reserve floor,
 * §50's mandate gating).
 */
class ClaimPurchaseMathTest {
    private static final double EPS = 1e-9;
    private static final double T1 = 25, T2 = 40, T3 = 50; // Factions' ClaimCost defaults

    // ------------------------------------------------------------ verdict

    @Test
    void onlyViceroyBuys() {
        assertEquals(ClaimPurchaseMath.Verdict.BUY, ClaimPurchaseMath.verdict(FactionDirectorMath.Mandate.VICEROY));
        assertEquals(ClaimPurchaseMath.Verdict.QUEUE, ClaimPurchaseMath.verdict(FactionDirectorMath.Mandate.STEWARD));
        assertEquals(ClaimPurchaseMath.Verdict.QUEUE, ClaimPurchaseMath.verdict(FactionDirectorMath.Mandate.ADVISOR));
        assertEquals(ClaimPurchaseMath.Verdict.QUEUE, ClaimPurchaseMath.verdict(FactionDirectorMath.Mandate.OFF));
    }

    // ------------------------------------------------------------ tiered cost

    @Test
    void tierBoundariesMirrorFactionsClaimCost() {
        assertEquals(25, ClaimPurchaseMath.tierCost(0, T1, T2, T3), EPS);
        assertEquals(25, ClaimPurchaseMath.tierCost(1, T1, T2, T3), EPS);
        assertEquals(25, ClaimPurchaseMath.tierCost(9, T1, T2, T3), EPS);
        assertEquals(40, ClaimPurchaseMath.tierCost(10, T1, T2, T3), EPS);
        assertEquals(40, ClaimPurchaseMath.tierCost(19, T1, T2, T3), EPS);
        assertEquals(50, ClaimPurchaseMath.tierCost(20, T1, T2, T3), EPS);
        assertEquals(50, ClaimPurchaseMath.tierCost(10_000, T1, T2, T3), EPS);
    }

    @Test
    void foundingClaimIsFree() {
        assertEquals(0, ClaimPurchaseMath.chargeFor(0, T1, T2, T3), EPS);
        assertEquals(25, ClaimPurchaseMath.chargeFor(1, T1, T2, T3), EPS);
        assertEquals(50, ClaimPurchaseMath.chargeFor(25, T1, T2, T3), EPS);
    }

    @Test
    void tierPricesAreInputsNotLaw() {
        // Retuned Factions prices flow straight through — no second price table.
        assertEquals(7, ClaimPurchaseMath.tierCost(3, 7, 8, 9), EPS);
        assertEquals(9, ClaimPurchaseMath.tierCost(30, 7, 8, 9), EPS);
        assertEquals(0, ClaimPurchaseMath.tierCost(30, -1, -1, -1), EPS); // negative config reads as free, never a charge
    }

    // ------------------------------------------------------------ spend gate

    @Test
    void spendGateNeedsBudgetAndFloor() {
        // Comfortably inside everything: action cap 100, daily cap 400, spent 0, treasury 1000, floor 250.
        assertTrue(ClaimPurchaseMath.canAfford(50, 0, 100, 400, 1000, 250));
        // Exactly at the floor after paying is allowed (the floor binds the slice, ≥ holds).
        assertTrue(ClaimPurchaseMath.canAfford(50, 0, 100, 400, 300, 250));
        // One coin past the floor refuses.
        assertFalse(ClaimPurchaseMath.canAfford(50, 0, 100, 400, 299, 250));
    }

    @Test
    void spendGateNeedsTheActionCap() {
        assertFalse(ClaimPurchaseMath.canAfford(50, 0, 40, 400, 1000, 250)); // single action above the action cap
        assertTrue(ClaimPurchaseMath.canAfford(40, 0, 40, 400, 1000, 250));
    }

    @Test
    void spendGateNeedsTheDailyCap() {
        assertFalse(ClaimPurchaseMath.canAfford(50, 380, 100, 400, 1000, 250)); // 380 + 50 > 400
        assertTrue(ClaimPurchaseMath.canAfford(50, 350, 100, 400, 1000, 250));  // exactly the cap holds
    }

    @Test
    void freeClaimsAlwaysPass() {
        assertTrue(ClaimPurchaseMath.canAfford(0, 999, 0, 0, 0, 500)); // a founding claim is never budget-blocked
    }

    @Test
    void refusalReasonsNameTheBindingGate() {
        assertEquals("exceeds the Director budget caps",
                ClaimPurchaseMath.refusalReason(50, 0, 40, 400, 1000, 250));
        assertEquals("would breach the reserve floor",
                ClaimPurchaseMath.refusalReason(50, 0, 100, 400, 299, 250));
        // Budget is reported before floor when both bind (§50's order).
        assertEquals("exceeds the Director budget caps",
                ClaimPurchaseMath.refusalReason(50, 0, 40, 400, 299, 250));
        assertEquals("", ClaimPurchaseMath.refusalReason(50, 0, 100, 400, 1000, 250));
    }
}
