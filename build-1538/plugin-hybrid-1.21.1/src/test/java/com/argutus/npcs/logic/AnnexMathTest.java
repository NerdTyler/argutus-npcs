package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static com.argutus.npcs.logic.AnnexMath.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * §49 (1.5.14): the annexation law as pure decisions — the full
 * verdict matrix with its precedence, the Director permission
 * split (Tyler's 2026-11-29 10:44 amendment), the transfer plan
 * (capital remap + mayor vacating in EVERY annexation), the
 * citizen townId remap, and the proposal-queue entry format.
 */
class AnnexMathTest {

    private static Facts facts(boolean own, boolean center, boolean capital, boolean alive, boolean cap, boolean party) {
        return new Facts(own, center, capital, alive, cap, party);
    }

    // ------------------------------------------------------------ verdict matrix

    @Test
    void baselineEligible() {
        assertEquals(Verdict.OK, judge(facts(false, true, false, true, false, false)));
        // A dead faction's non-capital town on owned ground is equally annexable.
        assertEquals(Verdict.OK, judge(facts(false, true, false, false, false, false)));
    }

    @Test
    void ownTownRefusesFirst() {
        assertEquals(Verdict.OWN_TOWN, judge(facts(true, true, false, true, false, false)));
        // Own town outranks every other failing fact at once.
        assertEquals(Verdict.OWN_TOWN, judge(facts(true, false, true, true, true, true)));
    }

    @Test
    void livingCapitalIsNeverAnnexable() {
        assertEquals(Verdict.LIVING_CAPITAL, judge(facts(false, true, true, true, false, false)));
        // The capital rule binds before the title deed is even examined.
        assertEquals(Verdict.LIVING_CAPITAL, judge(facts(false, false, true, true, false, false)));
        assertEquals(Verdict.LIVING_CAPITAL, judge(facts(false, false, true, true, true, true)));
    }

    @Test
    void deadCapitalIsAFreeCity() {
        assertEquals(Verdict.OK, judge(facts(false, true, true, false, false, false)));
        // ...but the ground is still the title deed.
        assertEquals(Verdict.CENTER_NOT_OWNED, judge(facts(false, false, true, false, false, false)));
    }

    @Test
    void centerNotOwnedRefuses() {
        assertEquals(Verdict.CENTER_NOT_OWNED, judge(facts(false, false, false, true, false, false)));
        // The deed outranks the cap and the party.
        assertEquals(Verdict.CENTER_NOT_OWNED, judge(facts(false, false, false, false, true, true)));
    }

    @Test
    void atCapRefuses() {
        assertEquals(Verdict.AT_CAP, judge(facts(false, true, false, true, true, false)));
        // The cap outranks the party in flight.
        assertEquals(Verdict.AT_CAP, judge(facts(false, true, false, true, true, true)));
    }

    @Test
    void partyOutRefuses() {
        assertEquals(Verdict.PARTY_OUT, judge(facts(false, true, false, true, false, true)));
        assertEquals(Verdict.PARTY_OUT, judge(facts(false, true, true, false, false, true)));
    }

    // ------------------------------------------------------------ Director permission split

    @Test
    void directorPermissionSplit() {
        // Pure NPC faction (no human member): the Director acts alone.
        assertEquals(Permission.AUTONOMOUS, permission(true, false));
        // Any human member: proposal only — never autonomous.
        assertEquals(Permission.PROPOSAL, permission(true, true));
        // Not Director-initiated (the leader's own command): no Director permission involved.
        assertEquals(Permission.NONE, permission(false, false));
        assertEquals(Permission.NONE, permission(false, true));
    }

    // ------------------------------------------------------------ transfer plan

    @Test
    void nonCapitalPlanKeepsIdAndVacatesMayor() {
        var plan = plan(false, "town-1", "town-2");
        assertFalse(plan.remapTownId());
        assertEquals("town-1", plan.townIdAfter());
        assertFalse(plan.capitalAfter());
        assertFalse(plan.remapCitizens());
        assertEquals("NONE", plan.mayorKindAfter()); // the seat falls vacant
    }

    @Test
    void capitalPlanRemapsIdAndVacatesMayor() {
        var plan = plan(true, "dead-faction-id", "fresh-id");
        assertTrue(plan.remapTownId());
        assertEquals("fresh-id", plan.townIdAfter());
        assertFalse(plan.capitalAfter()); // an annexed capital is a regular town under its new owner
        assertTrue(plan.remapCitizens());
        assertEquals("NONE", plan.mayorKindAfter());
    }

    // ------------------------------------------------------------ citizen townId remap

    @Test
    void capitalRemapRewritesTheCapitalsCitizens() {
        var plan = plan(true, "dead-faction-id", "fresh-id");
        // A capital citizen's assignment is BLANK (blank reads as the capital = owner id, §36).
        assertEquals("fresh-id", transferredTownId("", "dead-faction-id", "dead-faction-id", plan));
        // An explicit assignment to the old capital id remaps identically.
        assertEquals("fresh-id", transferredTownId("dead-faction-id", "dead-faction-id", "dead-faction-id", plan));
        // A citizen of ANOTHER town of the dead faction is not the capital's — untouched.
        assertEquals("other-town", transferredTownId("other-town", "dead-faction-id", "dead-faction-id", plan));
    }

    @Test
    void nonCapitalTransferNeverRewritesIds() {
        var plan = plan(false, "town-1", "ignored");
        assertEquals("town-1", transferredTownId("town-1", "victim-faction", "town-1", plan));
        assertEquals("", transferredTownId("", "victim-faction", "town-1", plan));
    }

    // ------------------------------------------------------------ proposal queue entries

    @Test
    void queueEntryRoundTrips() {
        String e = queueEntry("town-9", 123);
        assertEquals("town-9", queueTownId(e));
        assertEquals(123, queueDay(e));
        assertEquals("", queueTownId(null));
        assertEquals(-1, queueDay(null));
        assertEquals(-1, queueDay("town-9"));
        assertEquals("town-9", queueTownId("town-9"));
    }
}
