package com.argutus.npcs.logic;

/**
 * Director decision cadence (SPEC §46, 1.5.11): Tyler's ruling —
 * "speed up the decision making process SLIGHTLY" — as pure,
 * testable rules. Player-faction Directors get a SECOND decision
 * pass per day (16:00 Detroit; the full cycle stays at 04:00), and
 * within any decision pass the growth chain may compress. The class
 * exists so the three safety properties are provable without a
 * server:
 *
 *   1. DECISIONS ONLY. Every beat of the daily cycle is classified
 *      here. Economy beats (wages, pensions, food consumption,
 *      taxes) and life-cycle beats (aging, births, deaths) run on
 *      the FULL cycle and NOWHERE else — the 16:00 pass's entry
 *      point (NpcManager.directorDecisionsPass) reaches only the
 *      Director machinery, and this table is the contract it is
 *      tested against: a full day containing both passes charges
 *      every economy beat EXACTLY ONCE.
 *   2. SHARED DAILY BUDGETS. The Director's spent-today ledger is
 *      keyed to the day counter (DirectorEntry.spentDay vs
 *      TownStore.dayIndex), which advances once per day on the
 *      04:00 cycle and does NOT move at 16:00 — so the reset rule
 *      below is a no-op at the second pass and pass 1's spending
 *      stands against the same daily + per-action caps in pass 2
 *      (enforced by FactionDirectorMath.withinBudget, unchanged).
 *   3. HONEST COMPRESSION. The chain (housing → recruit → assign)
 *      may re-evaluate within a pass, bounded by MAX_CHAIN_ROUNDS
 *      total evaluations with a no-progress exit — but only on
 *      genuinely satisfied prerequisites: housingReady reads REAL
 *      free beds (bedCapacityOf counts completed houses only; a
 *      project under construction contributes zero beds and is
 *      deliberately not an input here). Build progress itself is
 *      never accelerated.
 *
 * NPC factions are excluded from the second pass entirely
 * (secondPassEligible) — their cadence and the Phase 9 handicap
 * block (incl. the 0.7× build factor) are untouched by §46.
 *
 * §55 ADDENDUM (1.5.17): Tyler's ruling 2026-11-29 12:34 EST —
 * "Decisions every 6 hours." The single 16:00 slot generalizes
 * to a configurable slot list (director.decision-pass-hours,
 * default 10/16/22): decisions-only passes at 04 (carried by the
 * full cycle) / 10 / 16 / 22 Detroit. The beat table above is
 * unchanged and still the contract — every slot runs the SAME
 * directorDecisionsPass body the 16:00 slot ran, so the
 * no-double-pay proof now extends over a four-pass day (pinned
 * in the tests). The slot due rule below is secondPassDue
 * generalized per slot, with the same semantics the 16:00 slot
 * always had: a slot whose hour has arrived fires ONCE on the
 * next scheduler tick (a missed slot catches up, never skips,
 * never doubles), decisions never precede the day's full cycle,
 * and a tick that ran the full cycle defers slots to the next
 * tick (one pass per tick — multiple due slots drain one per
 * tick, earliest first).
 */
public final class DecisionCadenceMath {
    private DecisionCadenceMath() {}

    /** The two pass kinds a day can contain. */
    public enum PassKind { FULL_DAILY, DECISIONS_ONLY }

    /**
     * The beats of the daily cycle, classified. ECONOMY and
     * LIFE_CYCLE beats are the money/life movement of the world;
     * DECISION beats are the Director thinking. The 16:00 pass runs
     * DECISION beats only.
     */
    public enum Beat {
        WAGES,               // economy — per-NPC daily wage (runDaily step 1)
        PENSIONS,            // economy — elder pension transfers (runDaily step 1)
        FOOD_CONSUMPTION,    // economy — drawFood (runDaily step 1)
        ADMIN_FEES,          // economy — citizen admin-fee sink (runDaily step 1)
        WEEKLY_TAX,          // economy — Monday purse tax (runDaily step 2)
        AGING,               // life-cycle — age +1, natural-death rolls (runDaily step 1)
        BIRTHS_AND_FAMILY,   // life-cycle — couples/foster/generations passes
        AWAY_WORK,           // simulation — §37 simulated labor yields (daily, not a Director decision)
        POLITICS,            // daily wave — membership/politics/suffrage (directorDaily tail, not a decision step)
        DIRECTOR_DECISIONS,  // decision — proposals, claim queueing, job assignment, recruiting, standing orders
        PROJECT_AUTOSTART    // decision — BuildEngine.checkAutoStart, reached via the housing step
    }

    /** Economy beats: money moves. FULL cycle only, exactly once per day. */
    public static boolean isEconomyBeat(Beat b) {
        return switch (b) {
            case WAGES, PENSIONS, FOOD_CONSUMPTION, ADMIN_FEES, WEEKLY_TAX -> true;
            default -> false;
        };
    }

    /** Life-cycle beats: people age, are born, die. FULL cycle only. */
    public static boolean isLifeCycleBeat(Beat b) {
        return b == Beat.AGING || b == Beat.BIRTHS_AND_FAMILY;
    }

    /** Decision beats: the only beats a DECISIONS_ONLY pass may run. */
    public static boolean isDecisionBeat(Beat b) {
        return b == Beat.DIRECTOR_DECISIONS || b == Beat.PROJECT_AUTOSTART;
    }

    /**
     * The routing table — the §46 contract. The FULL cycle runs
     * every beat (today's behaviour, unchanged). A DECISIONS_ONLY
     * pass runs decision beats and NOTHING else: no economy beat
     * and no life-cycle beat is reachable from it.
     */
    public static boolean beatRuns(Beat b, PassKind kind) {
        return switch (kind) {
            case FULL_DAILY -> true;
            case DECISIONS_ONLY -> isDecisionBeat(b);
        };
    }

    /** The second pass fires at this Detroit hour (the full cycle stays at 04:00). */
    public static final int SECOND_PASS_HOUR = 16;

    /**
     * Due rule for the 16:00 pass: the hour has arrived, today's
     * FULL cycle has completed (decisions never precede the day's
     * economy), the pass has not already run today, and the full
     * cycle did not run in this same tick (a catch-up cycle at
     * 16:0x earns its second look on the next tick, not instantly).
     */
    public static boolean secondPassDue(int hourOfDay, boolean fullCycleDoneToday,
                                        boolean decisionsPassDoneToday, boolean fullCycleRanThisTick) {
        return hourOfDay >= SECOND_PASS_HOUR && fullCycleDoneToday
                && !decisionsPassDoneToday && !fullCycleRanThisTick;
    }

    /** NPC factions never get the second pass — player factions only. */
    public static boolean secondPassEligible(boolean npcFaction) {
        return !npcFaction;
    }

    // ---------- §55 (1.5.17): the slot list — decisions every 6 hours ----------

    /** The full daily cycle's Detroit hour. A decisions slot here would duplicate the cycle's own decisions family, so the sanitizer drops it. */
    public static final int FULL_CYCLE_HOUR = 4;

    /**
     * Tyler's §59 default (2026-11-29 13:10: "let the npc director
     * make more decisions more often") — decisions-only passes
     * HOURLY: every Detroit hour except 4, where the full daily
     * cycle runs its own decisions family. This SUPERSEDES §55's
     * every-6-hours default ([10, 16, 22], live less than an hour
     * as 1.5.17); the slot machinery itself is §55's, unchanged,
     * and config can still dial any server back to a sparser list.
     * The brake is unchanged too: spent/sold ledgers reset only
     * when the day index turns, so the daily budget caps now bind
     * across all 24 passes combined — the Director may act hourly
     * but may not SPEND more per day than already allowed.
     */
    public static final java.util.List<Integer> DEFAULT_DECISION_PASS_HOURS = java.util.List.of(
            0, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23);

    /**
     * Sanitize the configured slot list (director.decision-pass-hours)
     * the codebase's tolerant way: entries outside 0–23 and the
     * full-cycle hour are dropped, duplicates collapse, the result
     * is sorted ascending. A null, empty or all-invalid list falls
     * back to the §59 hourly default — an empty config means "unset", never
     * "no decisions passes" (the §46 pass must survive a config that
     * predates the key).
     */
    public static java.util.List<Integer> decisionPassHours(java.util.List<Integer> configured) {
        if (configured == null) return DEFAULT_DECISION_PASS_HOURS;
        java.util.TreeSet<Integer> clean = new java.util.TreeSet<>();
        for (Integer h : configured) {
            if (h == null || h < 0 || h > 23 || h == FULL_CYCLE_HOUR) continue;
            clean.add(h);
        }
        return clean.isEmpty() ? DEFAULT_DECISION_PASS_HOURS : java.util.List.copyOf(clean);
    }

    /**
     * The §55 due rule: which decisions slot, if any, fires on this
     * scheduler tick. Returns the slot hour, or -1 for none.
     *
     * Per slot this is secondPassDue verbatim: the slot's hour has
     * arrived (hourOfDay >= slot), today's full cycle has completed
     * (decisions never precede the day's economy), the slot has not
     * already fired today, and the full cycle did not run in this
     * same tick. When several slots are due (the server was down
     * across two of them), the EARLIEST fires — one pass per tick,
     * the rest drain on the following ticks, so a missed slot is
     * delayed by minutes, never skipped and never doubled.
     */
    public static int nextDueSlot(int hourOfDay, java.util.List<Integer> slots,
                                  java.util.Set<Integer> firedToday,
                                  boolean fullCycleDoneToday, boolean fullCycleRanThisTick) {
        if (!fullCycleDoneToday || fullCycleRanThisTick) return -1;
        for (int slot : slots) {
            if (slot <= hourOfDay && (firedToday == null || !firedToday.contains(slot))) return slot;
        }
        return -1;
    }

    // ---------- the manual trigger (§47 amendment, 1.5.12) ----------

    /**
     * Why a faction does or does not receive a decisions pass — ONE
     * eligibility decision shared by the scheduled 16:00 pass and
     * the admin manual trigger (/npc director runpass), so the two
     * can never drift apart. Check order is the historical one:
     * NPC faction, Director book, mandate, §28 module toggle.
     */
    public enum PassEligibility { RUN, SKIP_NPC_FACTION, SKIP_NO_DIRECTOR, SKIP_MANDATE_OFF, SKIP_MODULE_OFF }

    public static PassEligibility passEligibility(boolean npcFaction, boolean hasDirector,
                                                  boolean mandateOff, boolean moduleEnabled) {
        if (npcFaction) return PassEligibility.SKIP_NPC_FACTION;
        if (!hasDirector) return PassEligibility.SKIP_NO_DIRECTOR;
        if (mandateOff) return PassEligibility.SKIP_MANDATE_OFF;
        if (!moduleEnabled) return PassEligibility.SKIP_MODULE_OFF;
        return PassEligibility.RUN;
    }

    /**
     * The manual trigger's watermark policy (§47 amendment): a
     * manual run stamps NOTHING. {@code lastDecisionsDate} belongs
     * to the scheduled 16:00 pass alone, so after a manual run the
     * due rule still sees the day's scheduled pass as not-yet-run
     * and it fires at 16:00 as usual. Manual runs are extra looks,
     * never a substitute for the scheduled one.
     *
     * §55: unchanged in the slot world — a manual run writes no
     * slot stamp either, so every scheduled slot still fires.
     */
    public static boolean manualRunStampsWatermark() {
        return false;
    }

    // ---------- shared daily budgets ----------

    /**
     * The spent-ledger reset rule, mirrored from the Director pass:
     * the ledger resets only when the day counter has moved. The
     * counter moves once, on the 04:00 cycle — between 04:00 and
     * 16:00 it is unchanged, so pass 1's spending carries over and
     * the SAME daily cap binds pass 2.
     */
    public static boolean shouldResetSpent(long spentDay, long currentDayIndex) {
        return spentDay != currentDayIndex;
    }

    /** True when the ledger on file belongs to the current day (pass 1's spend stands). */
    public static boolean spentCarriesOver(long spentDay, long currentDayIndex) {
        return spentDay == currentDayIndex;
    }

    // ---------- honest chain compression ----------

    /**
     * Total growth-chain evaluations allowed in ONE decision pass,
     * counting the pass's own decide() as round 1 — so at most two
     * re-evaluations. The chain has three links (housing → recruit
     * → assign); three evaluations let every link land in one pass
     * and no more. "Slightly", per the ruling.
     */
    public static final int MAX_CHAIN_ROUNDS = 3;

    /**
     * Housing is ready ONLY on real free beds. The bed count behind
     * this (bedCapacityOf) is bedded citizens + completed houses —
     * a house under construction contributes zero, so an underway
     * project can never satisfy this predicate. There is
     * deliberately no projectActive parameter: construction state
     * is not housing.
     */
    public static boolean housingReady(int freeBeds) {
        return freeBeds > 0;
    }

    /**
     * The compression loop's continuation rule: another
     * re-evaluation is allowed only while the previous round
     * actually progressed the chain (a hire landed or a job was
     * assigned) AND the round bound is unspent. No progress = exit,
     * exactly the discipline the growth loop already uses.
     */
    public static boolean chainMayContinue(int roundsUsed, boolean lastRoundProgressed) {
        return lastRoundProgressed && roundsUsed < MAX_CHAIN_ROUNDS;
    }
}
