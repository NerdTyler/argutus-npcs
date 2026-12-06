package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 3 (SPEC §25.11): access deepening, banded reports + decay, fog contract, bounded theft/sabotage, sweeps, Director NEVER. */
class EspionageMathTest {

    @Test void accessDeepensOverTime() {
        assertEquals(EspionageMath.Access.RESIDENT, EspionageMath.accessForDays(0, 7, 21));
        assertEquals(EspionageMath.Access.RESIDENT, EspionageMath.accessForDays(6, 7, 21));
        assertEquals(EspionageMath.Access.WORKER, EspionageMath.accessForDays(7, 7, 21));
        assertEquals(EspionageMath.Access.WORKER, EspionageMath.accessForDays(20, 7, 21));
        assertEquals(EspionageMath.Access.OFFICER, EspionageMath.accessForDays(21, 7, 21));
        assertEquals(EspionageMath.Access.NONE, EspionageMath.accessForDays(-1, 7, 21));
    }

    @Test void accessAlignsWithFactionsEnum() {
        // Same names/depth as Factions' EspionageAccess (NONE/RESIDENT/WORKER/OFFICER).
        assertEquals(EspionageMath.Access.WORKER, EspionageMath.Access.parse("WORKER"));
        assertEquals(EspionageMath.Access.OFFICER, EspionageMath.Access.parse("officer"));
        assertEquals(EspionageMath.Access.NONE, EspionageMath.Access.parse(""));
        assertEquals(EspionageMath.Access.NONE, EspionageMath.Access.parse("DEEP")); // unknown names never invent access
        assertEquals(EspionageMath.Access.OFFICER,
                EspionageMath.Access.best(EspionageMath.Access.RESIDENT, EspionageMath.Access.OFFICER));
        assertEquals(EspionageMath.Access.fromDepth(2), EspionageMath.Access.WORKER);
    }

    @Test void reportsAreBandedNeverExactAboveResident() {
        assertEquals(0, EspionageMath.bandWidth(1000, EspionageMath.Access.RESIDENT, 0.30, 0.15)); // public facts exact
        assertEquals(300, EspionageMath.bandWidth(1000, EspionageMath.Access.WORKER, 0.30, 0.15), 0.001);
        assertEquals(150, EspionageMath.bandWidth(1000, EspionageMath.Access.OFFICER, 0.30, 0.15), 0.001);
        double[] b = EspionageMath.band(1000, 300);
        assertTrue(b[0] <= 1000 && 1000 <= b[1], "honest band contains the truth");
        assertTrue(b[0] >= 0, "band never goes negative");
        // Topics gate by access: RESIDENT sees public facts only.
        assertEquals(java.util.List.of("PUBLIC"), EspionageMath.topicsFor(EspionageMath.Access.RESIDENT));
        assertTrue(EspionageMath.topicsFor(EspionageMath.Access.WORKER).contains("TREASURY"));
        assertFalse(EspionageMath.topicsFor(EspionageMath.Access.WORKER).contains("GARRISON"));
        assertTrue(EspionageMath.topicsFor(EspionageMath.Access.OFFICER).contains("IDEOLOGY_FAITH"));
        assertTrue(EspionageMath.topicsFor(EspionageMath.Access.NONE).isEmpty());
    }

    @Test void staleReportsDecay() {
        assertEquals(100, EspionageMath.decayedWidth(100, 0, 0.05), 0.001);
        assertEquals(150, EspionageMath.decayedWidth(100, 10, 0.05), 0.001); // +50% after 10 days
        assertFalse(EspionageMath.stale(7, 7));
        assertTrue(EspionageMath.stale(8, 7));
        assertEquals(0, EspionageMath.decayedWidth(0, 99, 0.05), 0.001); // exact public facts stay exact
    }

    @Test void falseBandsExcludeTheTruth() {
        double[] fb = EspionageMath.falseBand(1000, 150);
        assertTrue(1000 < fb[0] || 1000 > fb[1], "a double agent's band must NOT contain the true value");
        double[] fb2 = EspionageMath.falseBand(20, 5);
        assertTrue(20 < fb2[0] || 20 > fb2[1]);
        assertTrue(fb2[0] >= 0);
    }

    @Test void fogWidthContract() {
        assertEquals(-1, EspionageMath.fogWidth(EspionageMath.Access.NONE, 25, 15, 7), 0.001); // negative = no data
        assertEquals(25, EspionageMath.fogWidth(EspionageMath.Access.RESIDENT, 25, 15, 7), 0.001);
        assertEquals(15, EspionageMath.fogWidth(EspionageMath.Access.WORKER, 25, 15, 7), 0.001);
        assertEquals(7, EspionageMath.fogWidth(EspionageMath.Access.OFFICER, 25, 15, 7), 0.001); // deep access = narrow band
    }

    @Test void theftIsBoundedTransferAndSabotageIsBounded() {
        assertEquals(20, EspionageMath.stealAmount(1000, 0.02, 200), 0.001);
        assertEquals(200, EspionageMath.stealAmount(100_000, 0.02, 200), 0.001); // cap binds
        assertEquals(10, EspionageMath.stealAmount(500, 0.02, 200), 0.001);     // can never exceed what exists
        assertEquals(0, EspionageMath.stealAmount(0, 0.02, 200), 0.001);
        assertEquals(64, EspionageMath.sabotageLoss(10_000, 0.10, 64));         // item cap binds
        assertEquals(10, EspionageMath.sabotageLoss(100, 0.10, 64));
        assertEquals(3, EspionageMath.sabotageLoss(3, 1.0, 64));                 // never more than the stockpile
    }

    @Test void sweepMathScalesWithStaffingAndGovernmentBonuses() {
        double base = EspionageMath.sweepCatchChance(5, 0, 0.04, false, 1.5, false, 0.10, 0.85);
        assertEquals(0.20, base, 0.001);
        double techno = EspionageMath.sweepCatchChance(5, 0, 0.04, true, 1.5, false, 0.10, 0.85);
        assertEquals(0.30, techno, 0.001); // surveillance multiplier
        double fascist = EspionageMath.sweepCatchChance(5, 0, 0.04, false, 1.5, true, 0.10, 0.85);
        assertEquals(0.30, fascist, 0.001); // National Unity loyalty bonus
        assertEquals(0.85, EspionageMath.sweepCatchChance(100, 100, 0.04, true, 1.5, true, 0.10, 0.85), 0.001); // cap binds
        assertEquals(0, EspionageMath.sweepCatchChance(0, 0, 0.04, false, 1.5, false, 0.10, 0.85), 0.001);
    }

    @Test void exposureCombinesAndCaps() {
        assertEquals(0.10, EspionageMath.exposureChance(0.10, 1.0), 0.001);
        assertEquals(0.12, EspionageMath.exposureChance(0.10, 1.2), 0.001); // guards raise it
        assertEquals(0.90, EspionageMath.exposureChance(0.9, 5.0), 0.001);  // hard cap
        assertEquals(1.2, EspionageMath.defenseMultiplier(20, 0.01), 0.001);
    }

    @Test void boostScalesWithDepth() {
        assertEquals(0, EspionageMath.boostMultiplier(EspionageMath.Access.NONE, 0.25), 0.001);
        assertEquals(1.25, EspionageMath.boostMultiplier(EspionageMath.Access.RESIDENT, 0.25), 0.001);
        assertEquals(1.75, EspionageMath.boostMultiplier(EspionageMath.Access.OFFICER, 0.25), 0.001);
    }

    @Test void noAssassinationMissionExists() {
        // STRUCTURAL: the mission vocabulary is closed — observation, theft, sabotage, influence only.
        for (EspionageMath.Mission m : EspionageMath.Mission.values()) {
            assertFalse(m.name().contains("ASSASSIN"), m.name());
            assertFalse(m.name().contains("KILL"), m.name());
        }
        assertEquals(5, EspionageMath.Mission.values().length);
        assertNull(EspionageMath.Mission.parse("assassinate"));
        assertNull(EspionageMath.Mission.parse("kill-leader"));
        assertEquals(EspionageMath.Mission.OBSERVE, EspionageMath.Mission.parse(""));
        assertEquals(EspionageMath.Mission.STEAL_FUNDS, EspionageMath.Mission.parse("steal-funds"));
        assertTrue(EspionageMath.Mission.STEAL_FUNDS.offensive());
        assertFalse(EspionageMath.Mission.OBSERVE.offensive());
    }

    @Test void directorNeverOffensiveAgainstPlayerFactions() {
        // Director-controlled handler vs PLAYER target: observation only, every offensive mission refused.
        for (EspionageMath.Mission m : EspionageMath.Mission.values())
            assertEquals(m == EspionageMath.Mission.OBSERVE, EspionageMath.directorAllowed(m, true, true), m.name());
        // Director vs NPC target: unrestricted. Player-led handler vs anyone: unrestricted.
        for (EspionageMath.Mission m : EspionageMath.Mission.values()) {
            assertTrue(EspionageMath.directorAllowed(m, true, false), m.name());
            assertTrue(EspionageMath.directorAllowed(m, false, true), m.name());
        }
    }
}
