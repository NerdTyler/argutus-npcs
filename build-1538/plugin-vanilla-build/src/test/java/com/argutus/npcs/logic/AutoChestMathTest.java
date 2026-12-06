package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.AutoChestMath.*;

/**
 * §25.7 amendment extension (Tyler ruling 2026-11-28 15:13 EST):
 * AUTO-CHEST candidate eligibility, nearest selection, and the
 * missing-slot fill plan. The inviolable rules under test: existing
 * designations are NEVER overridden, a chest is only ever
 * DESIGNATED (never placed), and nothing outside owned claims is
 * eligible.
 */
class AutoChestMathTest {

    private static Candidate chest(int x, int y, int z, boolean inClaim) {
        return new Candidate(x, y, z, inClaim, true);
    }

    @Test void rejectionReasons() {
        assertEquals("NO_CANDIDATE", rejectionReason(null));
        assertEquals("NOT_A_CHEST", rejectionReason(new Candidate(0, 64, 0, true, false)));
        assertEquals("OUTSIDE_OWNED_CLAIMS", rejectionReason(chest(0, 64, 0, false)));
        assertNull(rejectionReason(chest(0, 64, 0, true)));
        assertTrue(isEligible(chest(3, 64, 3, true)));
        assertFalse(isEligible(chest(3, 64, 3, false)));
        assertFalse(isEligible(null));
    }

    @Test void nearestEligibleWinsSkippingInvalid() {
        // A closer chest outside owned claims and a closer non-chest must both be skipped.
        var outside = chest(1, 64, 0, false);
        var notChest = new Candidate(2, 64, 0, true, false);
        var near = chest(5, 64, 0, true);
        var far = chest(9, 64, 0, true);
        assertEquals(near, selectNearest(List.of(outside, notChest, far, near), 0, 0));
    }

    @Test void tieBreakIsDeterministic() {
        // Equal x/z distance: lower x wins, then lower z, then lower y.
        var a = chest(4, 70, 3, true);
        var b = chest(3, 64, 4, true);
        assertEquals(b, selectNearest(List.of(a, b), 0, 0));
        assertEquals(b, selectNearest(List.of(b, a), 0, 0));
        var low = chest(3, 60, 4, true);
        assertEquals(low, selectNearest(List.of(b, low), 0, 0));
    }

    @Test void noEligibleChestSelectsNothing() {
        assertNull(selectNearest(List.of(), 0, 0));
        assertNull(selectNearest(null, 0, 0));
        assertNull(selectNearest(List.of(chest(1, 64, 1, false)), 0, 0));
    }

    @Test void missingSlotsDetectsOnlyUndesignated() {
        assertEquals(List.of("food", "material"), missingSlots("", ""));
        assertEquals(List.of("food", "material"), missingSlots(null, null));
        assertEquals(List.of("material"), missingSlots("world;1;2;3", ""));
        assertEquals(List.of("food"), missingSlots("  ", "world;1;2;3"));
        assertEquals(List.of(), missingSlots("world;1;2;3", "world;4;5;6"));
    }

    @Test void oneChestFillsBothMissingSlots() {
        // The NPC-faction seed precedent: a single chest serves as both stores.
        assertEquals(List.of("food", "material"), planFills("", "", chest(2, 64, 2, true)));
    }

    @Test void planNeverOverridesExistingDesignations() {
        // Food already designated by hand: the plan fills ONLY material.
        assertEquals(List.of("material"), planFills("world;1;2;3", "", chest(2, 64, 2, true)));
        // Both designated: nothing to do even with a perfect chest next door.
        assertEquals(List.of(), planFills("world;1;2;3", "world;4;5;6", chest(2, 64, 2, true)));
    }

    @Test void noChestFoundIsANoOp() {
        // No candidate / ineligible candidate = empty plan = no state change.
        assertEquals(List.of(), planFills("", "", null));
        assertEquals(List.of(), planFills("", "", chest(2, 64, 2, false)));
        assertEquals(List.of(), planFills("", "", new Candidate(2, 64, 2, true, false)));
    }
}
