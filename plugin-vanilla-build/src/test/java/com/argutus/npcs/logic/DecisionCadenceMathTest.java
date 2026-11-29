package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.DecisionCadenceMath.*;
import static com.argutus.npcs.logic.GrowthLoopMath.Step;

/**
 * §46 (1.5.11): Director decision cadence — Tyler's "speed up the
 * decision making process SLIGHTLY". These are proofs, not smoke
 * tests, and they run against the PRODUCTION cores: the beat table
 * (DecisionCadenceMath), the budget gate the Director actually
 * calls (FactionDirectorMath.withinBudget via directorCanSpend),
 * and the growth loop's own decide().
 */
class DecisionCadenceMathTest {

    // ---------- the beat table: the decisions-only boundary ----------

    @Test void economyBeatsRunOnTheFullCycleOnly() {
        for (Beat b : Beat.values()) {
            if (!isEconomyBeat(b)) continue;
            assertTrue(beatRuns(b, PassKind.FULL_DAILY), b + " must run on the full cycle");
            assertFalse(beatRuns(b, PassKind.DECISIONS_ONLY),
                    b + " is an economy beat — the 16:00 pass must never reach it");
        }
        // The named economy beats, explicitly:
        assertTrue(isEconomyBeat(Beat.WAGES));
        assertTrue(isEconomyBeat(Beat.PENSIONS));
        assertTrue(isEconomyBeat(Beat.FOOD_CONSUMPTION));
        assertTrue(isEconomyBeat(Beat.WEEKLY_TAX));
    }

    @Test void lifeCycleBeatsRunOnTheFullCycleOnly() {
        for (Beat b : new Beat[]{Beat.AGING, Beat.BIRTHS_AND_FAMILY}) {
            assertTrue(isLifeCycleBeat(b));
            assertTrue(beatRuns(b, PassKind.FULL_DAILY));
            assertFalse(beatRuns(b, PassKind.DECISIONS_ONLY),
                    b + " is a life-cycle beat — nobody ages, is born or dies at 16:00");
        }
    }

    @Test void decisionBeatsRunOnBothPasses() {
        for (Beat b : Beat.values()) {
            if (!isDecisionBeat(b)) continue;
            assertTrue(beatRuns(b, PassKind.FULL_DAILY));
            assertTrue(beatRuns(b, PassKind.DECISIONS_ONLY), b + " is what the second pass is FOR");
        }
        assertTrue(isDecisionBeat(Beat.DIRECTOR_DECISIONS));
        assertTrue(isDecisionBeat(Beat.PROJECT_AUTOSTART));
    }

    @Test void everyBeatIsClassifiedAndTheFullCycleRunsAll() {
        for (Beat b : Beat.values()) {
            assertTrue(beatRuns(b, PassKind.FULL_DAILY), "the full cycle runs every beat, incl. " + b);
            boolean classified = isEconomyBeat(b) || isLifeCycleBeat(b) || isDecisionBeat(b)
                    || b == Beat.AWAY_WORK || b == Beat.POLITICS;
            assertTrue(classified, b + " must be classified — an unclassified beat is a hole in the boundary");
            assertFalse(beatRuns(b, PassKind.DECISIONS_ONLY) && !isDecisionBeat(b),
                    b + " leaks into the decisions pass");
        }
    }

    /**
     * THE NO-DOUBLE-PAY PROOF: simulate one full day containing BOTH
     * passes over the production routing table. Every economy beat
     * fires EXACTLY ONCE (on the 04:00 cycle); decision beats fire on
     * both passes — so a claim queueing or a job assignment CAN happen
     * at 16:00 while wages/stipends/food are never charged twice.
     */
    @Test void noDoublePayAcrossAFullDayWithBothPasses() {
        Map<Beat, Integer> fired = new EnumMap<>(Beat.class);
        for (PassKind pass : new PassKind[]{PassKind.FULL_DAILY, PassKind.DECISIONS_ONLY}) {
            for (Beat b : Beat.values()) {
                if (beatRuns(b, pass)) fired.merge(b, 1, Integer::sum);
            }
        }
        for (Beat b : Beat.values()) {
            if (isEconomyBeat(b) || isLifeCycleBeat(b)) {
                assertEquals(1, fired.getOrDefault(b, 0),
                        b + " must be charged exactly once in a two-pass day");
            }
            if (isDecisionBeat(b)) {
                assertEquals(2, fired.getOrDefault(b, 0),
                        b + " must be able to fire on BOTH passes");
            }
        }
        // And the second pass on its own moves no money and no lives:
        for (Beat b : Beat.values()) {
            if (beatRuns(b, PassKind.DECISIONS_ONLY)) {
                assertFalse(isEconomyBeat(b), b + " must not be an economy beat");
                assertFalse(isLifeCycleBeat(b), b + " must not be a life-cycle beat");
            }
        }
    }

    // ---------- shared daily budgets ----------

    /**
     * The carry-over proof: the day counter does not move between
     * 04:00 and 16:00, so the reset rule does not fire and pass 1's
     * ledger stands. Run through the PRODUCTION budget gate the
     * Director calls (directorCanSpend → withinBudget): with 400 of
     * the 500 daily cap spent at 04:00, a 150 action at 16:00 is
     * REFUSED (it would exceed the shared daily ceiling), a 100
     * action is allowed, and the per-action cap binds pass 2 too.
     */
    @Test void passOneSpendingBindsPassTwoThroughTheSharedDailyCap() {
        long day = 42;
        assertTrue(spentCarriesOver(day, day), "same day counter = pass 1's spend stands at 16:00");
        assertFalse(shouldResetSpent(day, day), "no reset between the two passes of one day");
        double spentAtFour = 400, dailyCap = 500, actionCap = 250;
        assertFalse(FactionDirectorMath.withinBudget(150, spentAtFour, actionCap, dailyCap),
                "400 + 150 exceeds the shared 500 daily cap — refused in pass 2");
        assertTrue(FactionDirectorMath.withinBudget(100, spentAtFour, actionCap, dailyCap),
                "400 + 100 is exactly the shared cap — allowed in pass 2");
        assertFalse(FactionDirectorMath.withinBudget(300, 0, actionCap, dailyCap),
                "the per-action cap binds the second pass exactly as it bound the first");
    }

    @Test void aNewDayResetsTheLedger() {
        assertTrue(shouldResetSpent(42, 43), "the counter moving (the next 04:00 cycle) resets the ledger");
        assertFalse(spentCarriesOver(42, 43));
    }

    // ---------- the due rule + NPC exclusion ----------

    @Test void secondPassDueOnlyAtSixteenAfterTheFullCycleOnce() {
        assertTrue(secondPassDue(16, true, false, false));
        assertTrue(secondPassDue(23, true, false, false), "a late first tick still earns the pass");
        assertFalse(secondPassDue(15, true, false, false), "not before 16:00");
        assertFalse(secondPassDue(4, true, false, false));
        assertFalse(secondPassDue(16, false, false, false), "decisions never precede the day's full cycle");
        assertFalse(secondPassDue(16, true, true, false), "never twice in one day");
        assertFalse(secondPassDue(16, true, false, true),
                "a catch-up full cycle this tick defers the second look to the next tick");
    }

    /** NPC EXCLUSION: an NPC faction is never decided twice — the predicate the runtime loop calls. */
    @Test void npcFactionsAreExcludedFromTheSecondPass() {
        assertFalse(secondPassEligible(true), "NPC faction: no 16:00 decisions, ever");
        assertTrue(secondPassEligible(false), "player faction: eligible");
    }

    // ---------- honest chain compression (against the production decide()) ----------

    private GrowthLoopMath.Dashboard dash(int citizens, int beds, int unemployed, boolean projectActive) {
        return new GrowthLoopMath.Dashboard(citizens, beds, 10, unemployed,
                1000, 100, 1, 30, false, projectActive);
    }

    private GrowthLoopMath.Plan decide(GrowthLoopMath.Dashboard d) {
        return GrowthLoopMath.decide(d, false, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 10, 5, true, 50);
    }

    /**
     * COMPRESSION, the honest case: housing ALREADY exists (6 beds,
     * 4 citizens). Round 1's plan recruits but cannot assign (nobody
     * is unemployed yet — the old one-day stall). The recruit lands,
     * and the SAME pass's re-evaluation sees the new unemployed
     * citizen and offers ASSIGN_JOBS: recruit + assign complete in
     * one pass, inside the round bound.
     */
    @Test void recruitAndAssignCompleteInOnePassWhenHousingExists() {
        int evaluations = 0;
        var plan = decide(dash(4, 6, 0, false)); evaluations++;
        assertTrue(plan.steps().contains(Step.GROW_POPULATION), "beds ahead of citizens: recruit offered");
        assertFalse(plan.steps().contains(Step.ASSIGN_JOBS), "nobody unemployed yet — the old stall");
        // The recruit lands (citizens 4 → 5, the new citizen is unemployed).
        var plan2 = decide(dash(5, 6, 1, false)); evaluations++;
        assertTrue(plan2.steps().contains(Step.ASSIGN_JOBS),
                "the same pass's re-evaluation assigns the citizen it just recruited");
        assertTrue(evaluations <= MAX_CHAIN_ROUNDS, "the whole chain fits inside the bound");
        assertTrue(chainMayContinue(1, true), "round 1 progressed → one re-evaluation is allowed");
    }

    /**
     * NO FABRICATION: beds exactly equal citizens and a house is
     * UNDER CONSTRUCTION (projectActive). The underway house counts
     * as NOTHING — decide() withholds GROW_POPULATION and names the
     * beds brake — so the chain cannot advance until the house is
     * genuinely finished. Compression never conjures a prerequisite.
     */
    @Test void underConstructionHousingNeverSatisfiesTheChain() {
        var plan = decide(dash(4, 4, 0, true));
        assertFalse(plan.steps().contains(Step.GROW_POPULATION),
                "a house under construction is not housing — no recruitment on its promise");
        assertTrue(plan.steps().contains(Step.SECURE_HOUSING));
        assertTrue(plan.pauseReasons().stream().anyMatch(s -> s.contains("beds")),
                "the brake is named honestly: " + plan.pauseReasons());
        assertFalse(housingReady(0), "zero free beds is not ready, whatever is being built");
        assertTrue(housingReady(1));
        // Even with an unemployed citizen waiting, no housing = the recruit link stays shut:
        var plan2 = decide(dash(4, 4, 1, true));
        assertFalse(plan2.steps().contains(Step.GROW_POPULATION));
        assertTrue(plan2.steps().contains(Step.ASSIGN_JOBS),
                "assigning EXISTING citizens is honest work and still runs");
    }

    @Test void chainBoundAndNoProgressExit() {
        assertEquals(3, MAX_CHAIN_ROUNDS, "three links, three evaluations — 'slightly', per the ruling");
        assertTrue(chainMayContinue(1, true));
        assertTrue(chainMayContinue(2, true));
        assertFalse(chainMayContinue(3, true), "the bound is hard: round 3 is the last evaluation");
        assertFalse(chainMayContinue(1, false), "no progress = exit, the growth loop's own discipline");
        assertFalse(chainMayContinue(2, false));
    }
}
