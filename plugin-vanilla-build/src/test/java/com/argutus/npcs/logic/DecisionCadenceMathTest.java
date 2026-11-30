package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    // ---------- the manual trigger (§47 amendment, 1.5.12) ----------

    /**
     * The manual trigger (/npc director runpass) reaches ONLY the
     * decisions entry: it routes through PassKind.DECISIONS_ONLY,
     * whose routing table (§46's no-double-pay proof above) makes
     * every economy and life-cycle beat unreachable. This pins the
     * classification the trigger inherits — a manual run can move
     * decisions and nothing else.
     */
    @Test void manualTriggerReachesDecisionsOnly() {
        for (Beat b : Beat.values()) {
            if (isEconomyBeat(b) || isLifeCycleBeat(b))
                assertFalse(beatRuns(b, PassKind.DECISIONS_ONLY), b + " must be unreachable from a manual run");
            if (isDecisionBeat(b))
                assertTrue(beatRuns(b, PassKind.DECISIONS_ONLY), b + " is what a manual run is for");
        }
    }

    /** The gates bind a manual run exactly as they bind the scheduled pass — one shared eligibility decision. */
    @Test void manualTriggerGatesStillBind() {
        assertEquals(PassEligibility.RUN, passEligibility(false, true, false, true));
        assertEquals(PassEligibility.SKIP_MANDATE_OFF, passEligibility(false, true, true, true),
                "a mandate-OFF faction does nothing, however the pass was triggered");
        assertEquals(PassEligibility.SKIP_NPC_FACTION, passEligibility(true, true, false, true),
                "NPC factions are never decided by this pass, manual or scheduled");
        assertEquals(PassEligibility.SKIP_NO_DIRECTOR, passEligibility(false, false, false, true));
        assertEquals(PassEligibility.SKIP_MODULE_OFF, passEligibility(false, true, false, false),
                "the §28 module toggle binds manual runs too");
        // Eligibility order is the historical one: NPC first, then book, mandate, toggle.
        assertEquals(PassEligibility.SKIP_NPC_FACTION, passEligibility(true, false, true, false));
    }

    /**
     * THE WATERMARK CHOICE (§47 amendment): a manual run stamps
     * nothing, so the scheduled pass remains due afterwards — the
     * observable consequence, pinned through the due rule itself:
     * with decisionsPassDoneToday still false (the manual run never
     * wrote the watermark), secondPassDue at 16:00 is still true.
     */
    @Test void manualRunLeavesTheScheduledPassDue() {
        assertFalse(manualRunStampsWatermark(), "the watermark belongs to the scheduled pass alone");
        assertTrue(secondPassDue(16, true, false, false),
                "after a manual run the 16:00 pass still fires — manual runs are extra looks, not substitutes");
    }

    // ---------- §55 (1.5.17) slot machinery, §59 (1.5.18) hourly default ----------

    @Test void decisionPassHoursDefaultAndSanitize() {
        // §59: the default is HOURLY (asserted in full in hourlyDefaultSanitizesToTwentyThreeSlots).
        assertEquals(DEFAULT_DECISION_PASS_HOURS, decisionPassHours(null), "no config at all = Tyler's §59 hourly default");
        assertEquals(DEFAULT_DECISION_PASS_HOURS, decisionPassHours(List.of()), "an empty list is unset, never 'no passes'");
        assertEquals(List.of(10, 16, 22), decisionPassHours(List.of(22, 10, 16, 16)), "a custom list is sorted + deduped (§55's list still works)");
        assertEquals(List.of(8, 20), decisionPassHours(List.of(20, 8)), "a custom list is honoured");
        assertEquals(List.of(10, 16), decisionPassHours(List.of(4, 10, 16)),
                "hour 4 is the full cycle's own hour — a decisions slot there would double its family, so it is dropped");
        assertEquals(DEFAULT_DECISION_PASS_HOURS, decisionPassHours(List.of(-1, 24, 99)), "all-invalid falls back to the default");
        assertEquals(List.of(0, 23), decisionPassHours(List.of(0, 23, -5, 24)), "boundary hours kept, junk dropped");
    }

    @Test void hourlyDefaultSanitizesToTwentyThreeSlotsWithFourExcluded() {
        var hourly = decisionPassHours(null);
        assertEquals(23, hourly.size(), "every hour of the day except one");
        assertFalse(hourly.contains(4), "hour 4 is the full daily cycle — never a decisions slot");
        assertTrue(hourly.contains(0) && hourly.contains(23) && hourly.contains(16));
        // Feeding the full 0–23 range through the sanitizer lands on the same 23.
        var all = new java.util.ArrayList<Integer>();
        for (int h = 0; h < 24; h++) all.add(h);
        assertEquals(hourly, decisionPassHours(all), "the sanitizer drops exactly hour 4 from a full day");
        // The day's shape under the hourly default: at 09:00 with nothing fired, the
        // earliest missed slot (0) is due — catch-up drains one per tick, earliest first.
        assertEquals(0, nextDueSlot(9, hourly, Set.of(), true, false));
        assertEquals(9, nextDueSlot(9, hourly, Set.of(0, 1, 2, 3, 5, 6, 7, 8), true, false),
                "with the morning drained, the current hour's own slot is due");
    }

    @Test void slotDueAcrossTheDay() {
        var slots = decisionPassHours(List.of(10, 16, 22)); // the §55 sparse list, still configurable
        assertEquals(-1, nextDueSlot(9, slots, Set.of(), true, false), "before the first slot");
        assertEquals(10, nextDueSlot(10, slots, Set.of(), true, false), "at the slot");
        assertEquals(-1, nextDueSlot(15, slots, Set.of(10), true, false), "between slots, 10 already fired");
        assertEquals(16, nextDueSlot(16, slots, Set.of(10), true, false));
        assertEquals(22, nextDueSlot(23, slots, Set.of(10, 16), true, false), "late evening: the last slot is due");
        assertEquals(-1, nextDueSlot(23, slots, Set.of(10, 16, 22), true, false), "all fired — same-day refire refused");
    }

    @Test void missedSlotsCatchUpEarliestFirstOnePerTick() {
        var slots = decisionPassHours(List.of(10, 16, 22));
        // Server down 09:00–17:05: at the first tick back BOTH 10 and 16 are due; the earliest fires.
        assertEquals(10, nextDueSlot(17, slots, Set.of(), true, false), "a missed slot catches up — it is never skipped");
        // Next tick: 10 is stamped, so 16 fires. Then nothing until 22.
        assertEquals(16, nextDueSlot(17, slots, Set.of(10), true, false));
        assertEquals(-1, nextDueSlot(17, slots, Set.of(10, 16), true, false));
        assertEquals(22, nextDueSlot(22, slots, Set.of(10, 16), true, false));
    }

    @Test void slotDueNeedsTheFullCycleAndDefersOnItsTick() {
        var slots = decisionPassHours(List.of(10, 16, 22));
        assertEquals(-1, nextDueSlot(16, slots, Set.of(), false, false), "decisions never precede the day's full cycle");
        assertEquals(-1, nextDueSlot(16, slots, Set.of(), true, true),
                "a catch-up full cycle this tick defers slots to the next tick (one pass per tick)");
        assertEquals(16, nextDueSlot(16, slots, Set.of(10), true, false),
                "with 10 already fired, the 16:00 slot itself is what is due at 16");
    }

    @Test void aNewDayStartsWithAFreshSlotGuard() {
        // The persisted guard is (date, fired set); the scheduler rolls the date and clears the
        // set, so on the new day the same hour is due again — pinned here as the empty-set case.
        var slots = decisionPassHours(List.of(10, 16, 22));
        assertEquals(10, nextDueSlot(10, slots, Set.of(), true, false), "yesterday's stamps must not leak into today");
    }

    /** The §55 slot rule with a single 16:00 slot IS the §46 rule — swept over every input combination. */
    @Test void slotRuleReducesToThe46RuleForTheSingle16Slot() {
        for (int hour = 0; hour < 24; hour++) {
            for (boolean fc : new boolean[]{false, true}) {
                for (boolean fired : new boolean[]{false, true}) {
                    for (boolean tick : new boolean[]{false, true}) {
                        int viaSlots = nextDueSlot(hour, List.of(16), fired ? Set.of(16) : Set.of(), fc, tick);
                        boolean via46 = secondPassDue(hour, fc, fired, tick);
                        assertEquals(via46 ? 16 : -1, viaSlots,
                                "hour=" + hour + " fc=" + fc + " fired=" + fired + " tick=" + tick);
                    }
                }
            }
        }
    }

    @Test void manualRunLeavesEverySlotDue() {
        assertFalse(manualRunStampsWatermark());
        var slots = decisionPassHours(List.of(10, 16, 22));
        assertEquals(10, nextDueSlot(10, slots, Set.of(), true, false),
                "a manual run stamps no slot — the scheduled 10:00 pass still fires after it");
    }

    /**
     * THE §55 NO-DOUBLE-PAY PROOF (unchanged under §59): the proof
     * is over the production routing table, so it holds for any
     * pass count — §55's four-pass day is the instance swept here;
     * §59's hourly day is 24 passes of the same two kinds. Over the
     * routing table every economy and life-cycle beat still fires
     * EXACTLY ONCE; decision beats fire once per decisions pass —
     * decisions hourly, wages exactly once a day.
     */
    @Test void noDoublePayAcrossAFourPassDay() {
        Map<Beat, Integer> fired = new EnumMap<>(Beat.class);
        var day = new PassKind[]{PassKind.FULL_DAILY, PassKind.DECISIONS_ONLY,
                PassKind.DECISIONS_ONLY, PassKind.DECISIONS_ONLY};
        for (PassKind pass : day) {
            for (Beat b : Beat.values()) {
                if (beatRuns(b, pass)) fired.merge(b, 1, Integer::sum);
            }
        }
        for (Beat b : Beat.values()) {
            if (isEconomyBeat(b) || isLifeCycleBeat(b))
                assertEquals(1, fired.getOrDefault(b, 0),
                        b + " must be charged exactly once in a four-pass day");
            if (isDecisionBeat(b))
                assertEquals(4, fired.getOrDefault(b, 0),
                        b + " fires on the full cycle and at all three slots");
        }
    }

    // ---------- honest chain compression (against the production decide()) ----------

    private GrowthLoopMath.Dashboard dash(int citizens, int beds, int unemployed, boolean projectActive) {
        return new GrowthLoopMath.Dashboard(citizens, beds, 10, unemployed,
                1000, 100, 1, 30, false, projectActive, Integer.MAX_VALUE);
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
