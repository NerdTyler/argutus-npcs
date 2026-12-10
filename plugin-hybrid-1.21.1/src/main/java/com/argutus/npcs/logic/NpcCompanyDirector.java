package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * NPC company director (SPEC §18.3): a PURE decision function.
 * Given a daily snapshot of one NPC company, it returns the ordered
 * actions the implementation takes at the 04:00 reset.
 * No state, no side effects — the same snapshot always decides the same.
 *
 * Open competition (SPEC §18.4, 1.5.50 — Tyler's order 2026-12-10):
 * NPC and player companies compete on the same board with no protective
 * shutdowns or handicaps, even if the players lose. A rival player
 * company is not an input to this verdict at all; the only wind-down
 * road left is insolvency.
 */
public final class NpcCompanyDirector {
    private NpcCompanyDirector() {}

    public enum Action {
        PAY_WAGES, HIRE, FIRE, POST_BUY_CONTRACT, ACCEPT_CONTRACT, DELIVER, EXPAND, ENTER_DEBT, WIND_DOWN
    }

    public record Snapshot(double treasury, double dailyCost, double treasuryThreshold,
                           int consecutiveBelowThresholdDays, int debtDays,
                           int workers, int workerCap, boolean inputsLow,
                           boolean contractAvailable,
                           boolean tierCanExpand, int hireReserveDays, int expandReserveDays) {}

    /**
     * §18.4 (1.5.50) re-charter eligibility: only a book the repealed rival
     * rule killed (WOUND_DOWN carrying its rivalSince stamp) may re-charter.
     * An insolvency wind-down carries no stamp and never auto-recharters.
     */
    public static boolean recharterEligible(String bookState, boolean rivalKilled) {
        return "WOUND_DOWN".equals(bookState) && rivalKilled;
    }

    public static List<Action> decide(Snapshot s) {
        // Sustained insolvency: Companies debt flow first, then wind down.
        if (s.consecutiveBelowThresholdDays() >= s.debtDays() + 3) {
            return List.of(Action.ENTER_DEBT, Action.WIND_DOWN);
        }
        if (s.treasury() < s.dailyCost() || s.consecutiveBelowThresholdDays() >= s.debtDays()) {
            return List.of(Action.ENTER_DEBT);
        }
        List<Action> actions = new ArrayList<>();
        actions.add(Action.PAY_WAGES);
        int daysAffordable = WageMath.daysAffordable(s.treasury() - s.dailyCost(), s.dailyCost());
        if (s.workers() > s.workerCap()) actions.add(Action.FIRE);
        if (s.inputsLow()) actions.add(Action.POST_BUY_CONTRACT);
        // Open board: a fulfilable contract is accepted and delivered at
        // once — no player-first window stands in front of it.
        if (s.contractAvailable()) { actions.add(Action.DELIVER); actions.add(Action.ACCEPT_CONTRACT); }
        if (s.workers() < s.workerCap() && daysAffordable >= s.hireReserveDays()) actions.add(Action.HIRE);
        if (s.tierCanExpand() && daysAffordable >= s.expandReserveDays()) actions.add(Action.EXPAND);
        return List.copyOf(actions);
    }
}
