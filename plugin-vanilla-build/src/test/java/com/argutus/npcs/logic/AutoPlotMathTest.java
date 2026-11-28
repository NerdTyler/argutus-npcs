package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.AutoPlotMath.*;

/** §25.7 amendment (Tyler ruling 2026-11-28): auto-plot candidate checks + auto-plan queue order. */
class AutoPlotMathTest {

    private static Candidate ok(int x, int z) {
        return new Candidate(x, z, true, false, 1, 1, false);
    }

    @Test void validCandidatePasses() {
        assertNull(rejectionReason(ok(10, 10), 3, 2));
        assertTrue(isValid(ok(10, 10), 3, 2));
    }

    @Test void rejectsOutsideOwnedClaims() {
        var c = new Candidate(0, 0, false, false, 0, 0, false);
        assertEquals("OUTSIDE_OWNED_CLAIMS", rejectionReason(c, 3, 2));
    }

    @Test void rejectsPlayerBlocks() {
        var c = new Candidate(0, 0, true, true, 0, 0, false);
        assertEquals("PLAYER_BLOCKS_OR_STRUCTURE", rejectionReason(c, 3, 2));
    }

    @Test void rejectsOverlap() {
        var c = new Candidate(0, 0, true, false, 0, 0, true);
        assertEquals("OVERLAPS_EXISTING_PLOT", rejectionReason(c, 3, 2));
    }

    @Test void rejectsTooSteepAndTooDeep() {
        assertEquals("TERRAIN_TOO_STEEP", rejectionReason(new Candidate(0, 0, true, false, 4, 0, false), 3, 2));
        assertEquals("CUT_TOO_DEEP", rejectionReason(new Candidate(0, 0, true, false, 0, 3, false), 3, 2));
        // At the limits exactly = allowed (config caps are inclusive).
        assertNull(rejectionReason(new Candidate(0, 0, true, false, 3, 2, false), 3, 2));
    }

    @Test void selectsNearestValidToHq() {
        var far = ok(55, 0);
        var nearInvalid = new Candidate(11, 0, true, true, 0, 0, false); // closer but occupied
        var near = ok(22, 0);
        var chosen = selectNearest(List.of(far, nearInvalid, near), 0, 0, 3, 2);
        assertEquals(near, chosen);
    }

    @Test void selectionIsDeterministicOnTies() {
        var a = ok(11, 11);
        var b = ok(-11, 11);
        // Both dist² = 242 from HQ; lower x wins regardless of input order.
        assertEquals(b, selectNearest(List.of(a, b), 0, 0, 3, 2));
        assertEquals(b, selectNearest(List.of(b, a), 0, 0, 3, 2));
    }

    @Test void noValidCandidateSelectsNothing() {
        var outside = new Candidate(0, 0, false, false, 0, 0, false);
        var steep = new Candidate(11, 0, true, false, 9, 0, false);
        assertNull(selectNearest(List.of(outside, steep), 0, 0, 3, 2));
        assertNull(selectNearest(List.of(), 0, 0, 3, 2));
    }

    @Test void autoPlanFollowsPlannerQueueOrder() {
        // The real TownPlanner order for a HAMLET fascist faction with a farmer industry (2 houses).
        var queue = TownPlanner.buildQueue(PopulationTiers.Tier.HAMLET, "fascist", "", Set.of("farmer"), Map.of());
        List<String> order = queue.stream().map(TownPlanner.Project::template).toList();
        assertEquals("CITIZEN_HOUSE", order.get(0)); // houses first, always
        assertEquals("CITIZEN_HOUSE", nextStockTemplate(order, Map.of(), Set.of()));
        // Two houses completed → next is the farmer industry shop, in queue order.
        assertEquals("BAKERY", nextStockTemplate(order, Map.of("CITIZEN_HOUSE", 2), Set.of()));
        // Everything completed → nothing left to auto-approve.
        Map<String, Integer> all = new java.util.HashMap<>();
        for (String t : order) all.merge(t, 1, Integer::sum);
        assertNull(nextStockTemplate(order, all, Set.of()));
    }

    @Test void autoPlanSkipsActiveTemplate() {
        List<String> order = List.of("CITIZEN_HOUSE", "CITIZEN_HOUSE", "WAREHOUSE");
        // One house done, one house ACTIVE → warehouse is next, not a second house start.
        assertEquals("WAREHOUSE", nextStockTemplate(order, Map.of("CITIZEN_HOUSE", 1), Set.of("CITIZEN_HOUSE")));
    }
}
