package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.AwayWorkMath.*;

/**
 * §37 (NPCs 1.5.2, Tyler order 2026-11-28 "make him do it even
 * when i am away, self running"): self-running NPCs. The
 * inviolable rules under test: the no-double-dipping rule (a
 * live-worked NPC is NEVER simulated), the exclusion matrix
 * (dead, prisoners, mercenaries, in-transit, children, agents,
 * strikers, service roles), the yield math with its rounding
 * pinned, the yield-table parser's forgiveness, and the builder
 * budget cap with the NPC-faction handicap applied.
 */
class AwayWorkMathTest {

    // An eligible baseline: everything on, active farmer, faction-owned, unwatched.
    private static Exclusion base() {
        return exclusion(true, true, true, "ACTIVE", "FARMER", "FACTION", false, false, false, false);
    }

    @Test
    void eligibleProductionWorkerPasses() {
        assertEquals(Exclusion.NONE, base());
        assertEquals(Exclusion.NONE, exclusion(true, true, true, "UNPAID_WARNING", "MINER", "PLAYER", false, false, false, false));
        assertEquals(Exclusion.NONE, exclusion(true, true, true, "ACTIVE", "BUILDER", "COMPANY", false, false, false, false));
    }

    @Test
    void liveWorkedIsNeverSimulated() {
        // THE no-double-dipping rule: live work always wins, simulation is the floor.
        assertEquals(Exclusion.LIVE_WORKED,
                exclusion(true, true, true, "ACTIVE", "FARMER", "FACTION", true, false, false, false));
        assertEquals(Exclusion.LIVE_WORKED,
                exclusion(true, true, true, "ACTIVE", "BUILDER", "FACTION", true, false, false, false));
    }

    @Test
    void switchesGateInOrder() {
        assertEquals(Exclusion.MASTER_OFF, exclusion(false, false, false, "DEAD", "RESIDENT", "BAND", true, true, true, true));
        assertEquals(Exclusion.MODULE_OFF, exclusion(true, false, true, "ACTIVE", "FARMER", "FACTION", false, false, false, false));
        assertEquals(Exclusion.DIRECTOR_OFF, exclusion(true, true, false, "ACTIVE", "FARMER", "FACTION", false, false, false, false));
    }

    @Test
    void deadQuitDisabledExcluded() {
        for (String s : new String[]{"DEAD", "QUIT", "DISABLED"})
            assertEquals(Exclusion.DEAD_OR_GONE, exclusion(true, true, true, s, "FARMER", "FACTION", false, false, false, false), s);
    }

    @Test
    void prisonerMercenaryTransitChildAgentExcluded() {
        assertEquals(Exclusion.PRISONER, exclusion(true, true, true, "PRISONER", "FARMER", "FACTION", false, false, false, false));
        assertEquals(Exclusion.MERCENARY, exclusion(true, true, true, "ACTIVE", "FARMER", "BAND", false, false, false, false));
        assertEquals(Exclusion.IN_TRANSIT, exclusion(true, true, true, "ACTIVE", "FARMER", "FACTION", false, false, true, false));
        assertEquals(Exclusion.CHILD, exclusion(true, true, true, "ACTIVE", "FARMER", "FACTION", false, true, false, false));
        assertEquals(Exclusion.AGENT, exclusion(true, true, true, "ACTIVE", "FARMER", "FACTION", false, false, false, true));
    }

    @Test
    void strikersAndIdleDoNotSimulate() {
        // willWork states only (ACTIVE / UNPAID_WARNING): a striker produces nothing, watched or not.
        assertEquals(Exclusion.NOT_WORKING, exclusion(true, true, true, "ON_STRIKE", "FARMER", "FACTION", false, false, false, false));
        assertEquals(Exclusion.NOT_WORKING, exclusion(true, true, true, "IDLE", "FARMER", "FACTION", false, false, false, false));
    }

    @Test
    void serviceAndSocialRolesExcluded() {
        for (String role : new String[]{"RESIDENT", "BANKER", "BROKER", "SHOPKEEPER", "HEALER", "PRIEST", "TEACHER", "AMBASSADOR", "GUARD", "HAULER"})
            assertEquals(Exclusion.ROLE_EXCLUDED, exclusion(true, true, true, "ACTIVE", role, "FACTION", false, false, false, false), role);
    }

    @Test
    void roleClassification() {
        assertEquals(SimKind.PRODUCTION, kindForRole("FARMER"));
        assertEquals(SimKind.PRODUCTION, kindForRole("WOODCUTTER"));
        assertEquals(SimKind.PRODUCTION, kindForRole("FISHER"));
        assertEquals(SimKind.PRODUCTION, kindForRole("MINER"));
        assertEquals(SimKind.PRODUCTION, kindForRole("DIGGER"));
        assertEquals(SimKind.BUILDER, kindForRole("BUILDER"));
        assertEquals(SimKind.NONE, kindForRole("GUARD"));
        assertEquals(SimKind.NONE, kindForRole(null));
    }

    @Test
    void levelMultMirrorsLiveBonus() {
        // Live precedent: the bonus is effectiveLevel/cap x 25% — a level-1 NPC
        // already holds 1/10 of it (+2.5%); +25% at perk cap 10, prestige adds nothing.
        assertEquals(1.025, levelMult(1, 10, 25), 1e-9);
        assertEquals(1.125, levelMult(5, 10, 25), 1e-9);
        assertEquals(1.25, levelMult(10, 10, 25), 1e-9);
        assertEquals(1.25, levelMult(30, 10, 25), 1e-9);
        assertEquals(1.0, levelMult(10, 10, 0), 1e-9);
    }

    @Test
    void yieldRoundingPinned() {
        // Round-half-up of base x efficiency x level x trait.
        assertEquals(4, yieldAmount(8, 0.5, 1.0, 1.0));    // the default farmer wheat line
        assertEquals(2, yieldAmount(3, 0.5, 1.0, 1.0));    // 1.5 rounds up
        assertEquals(1, yieldAmount(1, 0.5, 1.0, 1.0));    // 0.5 rounds up — the miner's daily iron
        assertEquals(5, yieldAmount(8, 0.5, 1.25, 1.0));   // max level bonus
        assertEquals(2, yieldAmount(8, 0.5, 1.0, 0.5));    // a halving trait
        assertEquals(0, yieldAmount(8, 0.0, 1.0, 1.0));    // efficiency 0 = no yield
        assertEquals(8, yieldAmount(8, 1.0, 1.0, 1.0));    // efficiency 1 = full table
        assertEquals(8, yieldAmount(8, 2.0, 1.0, 1.0));    // efficiency clamps at 1
        assertEquals(0, yieldAmount(0, 0.5, 1.0, 1.0));
        assertEquals(0, yieldAmount(-4, 0.5, 1.0, 1.0));
    }

    @Test
    void yieldTableParsingForgiving() {
        assertEquals(Map.of("WHEAT", 8, "CARROT", 4), parseYieldTable("WHEAT:8,CARROT:4"));
        assertEquals(Map.of("OAK_LOG", 10), parseYieldTable(" oak_log : 10 "));
        assertTrue(parseYieldTable("").isEmpty());
        assertTrue(parseYieldTable(null).isEmpty());
        // Malformed entries are skipped, never fatal: no colon, bad number, zero, negative, blank item.
        assertEquals(Map.of("COAL", 3), parseYieldTable("COBBLESTONE,COAL:3,RAW_IRON:x,DIRT:0,SAND:-2,:5"));
    }

    @Test
    void defaultTablesSane() {
        assertEquals(Map.of("WHEAT", 8, "CARROT", 4, "POTATO", 4), defaultYieldTable("FARMER"));
        assertEquals(Map.of("OAK_LOG", 10), defaultYieldTable("WOODCUTTER"));
        assertEquals(Map.of("COD", 3, "SALMON", 2), defaultYieldTable("FISHER"));
        assertEquals(Map.of("COBBLESTONE", 12, "COAL", 3, "RAW_IRON", 1), defaultYieldTable("MINER"));
        assertEquals(Map.of("DIRT", 12, "GRAVEL", 3, "SAND", 3), defaultYieldTable("DIGGER"));
        assertTrue(defaultYieldTable("BUILDER").isEmpty());
        assertTrue(defaultYieldTable("RESIDENT").isEmpty());
        assertTrue(defaultYieldTable(null).isEmpty());
    }

    @Test
    void builderBudgetCapping() {
        assertEquals(200, builderBudget(200, 1.0));       // player faction: full cap
        assertEquals(140, builderBudget(200, 0.7));       // NPC faction: x0.7 cadence handicap
        assertEquals(1, builderBudget(1, 0.7));           // a positive budget never scales to nothing
        assertEquals(0, builderBudget(0, 1.0));           // zero disables the pass
        assertEquals(0, builderBudget(-5, 0.7));
        assertEquals(200, builderBudget(200, 1.5));       // handicap clamps at 1
    }
}
