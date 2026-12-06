package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.ReleaseMath.check;

/**
 * §38 (NPCs 1.5.3, Tyler order 2026-11-28 "yes, a release to the
 * town"): the release gate matrix. The inviolable rules under
 * test: only a player's OWN household worker can be released;
 * the dead, prisoners, thralls, children and cover agents never
 * change allegiance this way; the releaser must belong to the
 * receiving faction; and the caps refuse at exactly the counts
 * the hire path would refuse at (count == cap refuses, cap - 1
 * passes). Gate precedence is pinned — the FIRST matching gate
 * is the reported reason.
 */
class ReleaseMathTest {

    // An eligible baseline: module on, own ACTIVE adult worker, in a faction, room everywhere.
    private static String base() {
        return check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20);
    }

    @Test
    void eligibleHouseholdWorkerPasses() {
        assertNull(base());
        // Strikers and the unpaid are still household staff — the town inherits their state.
        assertNull(check(true, "PLAYER", true, "WORKER", "ON_STRIKE", false, false, false, true, 3, 20, true, 2, 20));
        assertNull(check(true, "PLAYER", true, "WORKER", "UNPAID_WARNING", false, false, false, true, 3, 20, true, 2, 20));
        assertNull(check(true, "PLAYER", true, "WORKER", "IDLE", false, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void citizensModuleOffRefuses() {
        assertEquals("module-off",
                check(false, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void onlyHouseholdStaffCanBeReleased() {
        // Company staff, faction citizens and band soldiers are not the releaser's to give.
        assertEquals("not-household",
                check(true, "COMPANY", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
        assertEquals("not-household",
                check(true, "FACTION", false, "CITIZEN", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
        assertEquals("not-household",
                check(true, "BAND", false, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void someoneElsesWorkerRefuses() {
        assertEquals("not-owner",
                check(true, "PLAYER", false, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void citizensAreNotReleased() {
        // A household citizen (hired factionless) is not a worker — nothing to release.
        assertEquals("not-a-worker",
                check(true, "PLAYER", true, "CITIZEN", "ACTIVE", false, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void theGoneCannotChangeAllegiance() {
        for (String state : new String[]{"DEAD", "QUIT", "DISABLED"}) {
            assertEquals("gone",
                    check(true, "PLAYER", true, "WORKER", state, false, false, false, true, 3, 20, true, 2, 20), state);
        }
    }

    @Test
    void prisonersAndThrallsRefuse() {
        assertEquals("prisoner",
                check(true, "PLAYER", true, "WORKER", "PRISONER", false, false, false, true, 3, 20, true, 2, 20));
        // A thrall rides the prisoner state too; with the state cleared the flag alone still refuses.
        assertEquals("thrall",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", true, false, false, true, 3, 20, true, 2, 20));
    }

    @Test
    void childrenAndAgentsRefuse() {
        assertEquals("child",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, true, false, true, 3, 20, true, 2, 20));
        assertEquals("agent",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, true, true, 3, 20, true, 2, 20));
    }

    @Test
    void releaserMustBelongToAFaction() {
        assertEquals("no-faction",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, false, 3, 20, true, 2, 20));
    }

    @Test
    void factionCapRefusesAtTheHireBoundary() {
        // Counted exactly as hire counts: at the cap refuses, one below passes.
        assertEquals("faction-cap",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 20, 20, true, 2, 20));
        assertEquals("faction-cap",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 25, 20, true, 2, 20));
        assertNull(check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 19, 20, true, 2, 20));
    }

    @Test
    void townCapAppliesOnlyWhenTownsAreOn() {
        assertEquals("town-cap",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 20, 20));
        assertNull(check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, true, 19, 20));
        // Towns off: the destination-town count is never consulted.
        assertNull(check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, true, 3, 20, false, 99, 20));
    }

    @Test
    void gatePrecedenceIsPinned() {
        // Module beats everything; household beats ownership; state beats membership; caps come last.
        assertEquals("module-off",
                check(false, "BAND", false, "CITIZEN", "DEAD", true, true, true, false, 99, 20, true, 99, 20));
        assertEquals("not-household",
                check(true, "COMPANY", false, "WORKER", "DEAD", false, false, false, false, 99, 20, true, 99, 20));
        assertEquals("gone",
                check(true, "PLAYER", true, "WORKER", "DEAD", false, false, false, false, 99, 20, true, 99, 20));
        assertEquals("no-faction",
                check(true, "PLAYER", true, "WORKER", "ACTIVE", false, false, false, false, 99, 20, true, 99, 20));
    }
}
