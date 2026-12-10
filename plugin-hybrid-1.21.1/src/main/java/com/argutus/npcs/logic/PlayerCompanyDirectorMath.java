package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Player-company Director (SPEC §78, NPCs 1.5.38 — Tyler's order
 * 2026-12-06: "add it so the companies can be auto run"). Pure
 * logic in the NpcCompanyDirector shape: given a daily snapshot of
 * one PLAYER-founded company whose CEO has opted in, decide the
 * ordered actions for the daily beat. The manager gathers the
 * facts and executes; the same snapshot always decides the same.
 *
 * THE SHAPE OF THE LAW: this is the NPC-company director's
 * discipline pointed at a player's company, on the §76 rails —
 * not a second automation style. HIRE draws from the manual
 * door's exact eligibility pool (the CEO's household workers
 * first, then the CEO's faction's resident citizens — the manager
 * orders the pool; this class judges only whether a hire may
 * happen), the hired keep their trades, and wages ride the
 * company payroll that already exists. SHED is the mirror of the
 * manual release: employees return to the CEO's faction as
 * citizens, most-recently-hired first (the manager orders the
 * roster by the Companies roster's hire stamps), until the roster
 * fits the payroll reserve again — a company must never leave its
 * NPC employees to rot into unpaid strikes while a shed would
 * prevent it. FEED and DELIVER are the NPC director's contract
 * actions verbatim: provisions judged the same way (total company
 * storage under the same floor), a treasury-funded BREAD buy
 * contract; delivery from the open board (no player-first window
 * since 1.5.50 — §18.4 open competition),
 * fulfilled from company storage.
 *
 * THE RESERVE is the one number that governs both directions:
 * npc-companies.hire-reserve-days (7) days of payroll. Hiring
 * requires the treasury to hold that many days for the roster AS
 * IT WOULD BE (current roster cost + the candidate's cost);
 * shedding triggers when the treasury no longer holds it for the
 * roster AS IT IS. The cap (caps.workers-per-company) binds both
 * ways: no hire at the cap, and a roster found above the cap
 * sheds back to it.
 *
 * HARD FENCES (structural, not policy): the verdict speaks only
 * about NPC employees. Player members and roles, claims,
 * diplomacy, prices and the CEO's faction Director/mandate are
 * not inputs and never outputs. With the Companies hook down the
 * manager never calls this at all — no snapshot, no actions.
 */
public final class PlayerCompanyDirectorMath {
    private PlayerCompanyDirectorMath() {}

    public enum Action { SHED, POST_BUY_CONTRACT, DELIVER, HIRE }

    /**
     * @param treasury          the company's treasury balance
     * @param rosterDailyCost   the current NPC employees' combined daily cost (wages + admin fees, the payroll pass's own figures)
     * @param candidateDailyCost the cheapest eligible candidate's daily cost (0 when the pool is empty)
     * @param employees         current NPC employees of the company on this server
     * @param workerCap         caps.workers-per-company
     * @param eligiblePool      hireable NPCs in the §76 pool (CEO's workers + CEO's faction's resident citizens)
     * @param hireReserveDays   npc-companies.hire-reserve-days
     * @param inputsLow         provisions low, judged as the NPC-company director judges them (total company storage under its floor)
     * @param deliverableReady  an open delivery contract the company can fulfil from storage exists
     */
    public record Snapshot(double treasury, double rosterDailyCost, double candidateDailyCost,
                           int employees, int workerCap, int eligiblePool, int hireReserveDays,
                           boolean inputsLow, boolean deliverableReady) {}

    /**
     * §84 (1.5.46): the cap as it binds THIS company. A CEO on
     * caps.unlimited-ceos is exempt: the cap binds neither his
     * Director's hires nor its shed-to-cap — the effective cap is
     * unbounded, and only the payroll-reserve shed (shedNeeded,
     * untouched) still prunes his roster. Everyone else reads the
     * configured cap unchanged.
     */
    public static int effectiveCap(int cap, boolean capExempt) {
        return capExempt ? Integer.MAX_VALUE : cap;
    }

    /** The shed verdict for one roster state: employees exist and the treasury no longer holds the reserve for them. */
    public static boolean shedNeeded(double treasury, double rosterDailyCost, int employees, int hireReserveDays) {
        return employees > 0 && rosterDailyCost > 0 && treasury < rosterDailyCost * hireReserveDays;
    }

    public static List<Action> decide(Snapshot s) {
        List<Action> actions = new ArrayList<>();
        if (s.employees() > s.workerCap() || shedNeeded(s.treasury(), s.rosterDailyCost(), s.employees(), s.hireReserveDays())) {
            actions.add(Action.SHED);
        }
        if (s.inputsLow()) actions.add(Action.POST_BUY_CONTRACT);
        if (s.deliverableReady()) actions.add(Action.DELIVER);
        if (s.employees() < s.workerCap() && s.eligiblePool() > 0
                && s.treasury() >= (s.rosterDailyCost() + s.candidateDailyCost()) * s.hireReserveDays()) {
            actions.add(Action.HIRE);
        }
        return List.copyOf(actions);
    }
}
