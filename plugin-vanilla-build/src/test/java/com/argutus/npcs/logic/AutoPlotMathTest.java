package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.AutoPlotMath.*;

/**
 * Auto-plot candidate checks (§25.7 amendment; RELAXED by §47,
 * 1.5.12) + auto-plan queue order. §47 law: candidates are judged
 * on GROUND facts (canopy excluded by the sampling discipline) —
 * trees are clearable, the slope test is the §42 envelope
 * (groundDelta ≤ 2 × terraform cap), and water/lava, foreign
 * claims, structures and overlaps still reject.
 */
class AutoPlotMathTest {

    private static final int CAP = 3;   // director.terraform.max-height-delta default

    private static Candidate ok(int x, int z) {
        return new Candidate(x, z, true, false, false, false, false, 1, false);
    }

    @Test void validCandidatePasses() {
        assertNull(rejectionReason(ok(10, 10), CAP));
        assertTrue(isValid(ok(10, 10), CAP));
    }

    /** §47, Tyler's words: "find one even if it has trees" — a forested plot inside the envelope PASSES. */
    @Test void forestedPlotPasses() {
        var forest = new Candidate(0, 0, true, false, false, false, true, 5, false);
        assertNull(rejectionReason(forest, CAP));
        assertTrue(isValid(forest, CAP));
    }

    @Test void rejectsOutsideOwnedClaims() {
        var c = new Candidate(0, 0, false, false, false, false, false, 0, false);
        assertEquals("OUTSIDE_OWNED_CLAIMS", rejectionReason(c, CAP));
    }

    @Test void rejectsForeignClaimInBothJudges() {
        var c = new Candidate(0, 0, false, true, false, false, false, 0, false);
        assertEquals("FOREIGN_CLAIM", rejectionReason(c, CAP));
        assertEquals("FOREIGN_CLAIM", fallbackRejectionReason(c, CAP));
    }

    @Test void rejectsWaterOrLava() {
        var wet = new Candidate(0, 0, true, false, true, false, false, 0, false);
        assertEquals("WATER_OR_LAVA_AT_PLOT", rejectionReason(wet, CAP));
        assertEquals("WATER_OR_LAVA_AT_PLOT", fallbackRejectionReason(wet, CAP));
    }

    @Test void rejectsPlayerBlocks() {
        var c = new Candidate(0, 0, true, false, false, true, false, 0, false);
        assertEquals("PLAYER_BLOCKS_OR_STRUCTURE", rejectionReason(c, CAP));
    }

    @Test void rejectsOverlap() {
        var c = new Candidate(0, 0, true, false, false, false, false, 0, true);
        assertEquals("OVERLAPS_EXISTING_PLOT", rejectionReason(c, CAP));
    }

    /** The envelope is the §42 standard: groundDelta ≤ 2 × cap passes (inclusive); beyond rejects. */
    @Test void slopeEnvelopeIsTheSiteSurveyStandard() {
        assertNull(rejectionReason(new Candidate(0, 0, true, false, false, false, false, 6, false), CAP));
        assertEquals("SLOPE_BEYOND_ENVELOPE",
                rejectionReason(new Candidate(0, 0, true, false, false, false, false, 7, false), CAP));
    }

    /** The fallback judge judges unclaimed land: ownership is not required, every other check still binds. */
    @Test void fallbackJudgeIgnoresOwnershipOnly() {
        var unclaimed = new Candidate(0, 0, false, false, false, false, true, 2, false);
        assertEquals("OUTSIDE_OWNED_CLAIMS", rejectionReason(unclaimed, CAP));
        assertNull(fallbackRejectionReason(unclaimed, CAP));
        assertTrue(isFallbackValid(unclaimed, CAP));
        var unclaimedSteep = new Candidate(0, 0, false, false, false, false, false, 9, false);
        assertEquals("SLOPE_BEYOND_ENVELOPE", fallbackRejectionReason(unclaimedSteep, CAP));
        var unclaimedBuilt = new Candidate(0, 0, false, false, false, true, false, 0, false);
        assertEquals("PLAYER_BLOCKS_OR_STRUCTURE", fallbackRejectionReason(unclaimedBuilt, CAP));
    }

    @Test void selectsNearestValidToHq() {
        var far = ok(55, 0);
        var nearInvalid = new Candidate(11, 0, true, false, false, true, false, 0, false); // closer but occupied
        var near = ok(22, 0);
        var chosen = selectNearest(List.of(far, nearInvalid, near), 0, 0, CAP);
        assertEquals(near, chosen);
    }

    @Test void selectionIsDeterministicOnTies() {
        var a = ok(11, 11);
        var b = ok(-11, 11);
        // Both dist² = 242 from HQ; lower x wins regardless of input order.
        assertEquals(b, selectNearest(List.of(a, b), 0, 0, CAP));
        assertEquals(b, selectNearest(List.of(b, a), 0, 0, CAP));
    }

    @Test void noValidCandidateSelectsNothing() {
        var outside = new Candidate(0, 0, false, false, false, false, false, 0, false);
        var steep = new Candidate(11, 0, true, false, false, false, false, 9, false);
        assertNull(selectNearest(List.of(outside, steep), 0, 0, CAP));
        assertNull(selectNearest(List.of(), 0, 0, CAP));
    }

    @Test void fallbackSelectionPicksNearestUnclaimed() {
        var near = new Candidate(11, 0, false, false, false, false, false, 1, false);
        var far = new Candidate(55, 0, false, false, false, false, false, 1, false);
        assertEquals(near, selectNearestFallback(List.of(far, near), 0, 0, CAP));
        // A foreign-claimed candidate is never selected, however near.
        var foreign = new Candidate(3, 0, false, true, false, false, false, 0, false);
        assertNull(selectNearestFallback(List.of(foreign), 0, 0, CAP));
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
