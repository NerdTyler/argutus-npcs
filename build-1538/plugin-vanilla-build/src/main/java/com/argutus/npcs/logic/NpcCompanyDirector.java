package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * NPC company director (SPEC §18.3): a PURE decision function.
 * Given a daily snapshot of one NPC company, it returns the ordered
 * actions the (future) implementation would take at the 04:00 reset.
 * No state, no side effects — the same snapshot always decides the same.
 *
 * Player supremacy is structural here: contracts are only accepted from
 * the expired player-first pool, and a rival player company's expired
 * countdown winds the NPC company down instead of fighting it.
 */
public final class NpcCompanyDirector {
    private NpcCompanyDirector() {}

    public enum Action {
        PAY_WAGES, HIRE, FIRE, POST_BUY_CONTRACT, ACCEPT_CONTRACT, DELIVER, EXPAND, ENTER_DEBT, WIND_DOWN
    }

    public record Snapshot(double treasury, double dailyCost, double treasuryThreshold,
                           int consecutiveBelowThresholdDays, int debtDays,
                           int workers, int workerCap, boolean inputsLow,
                           boolean deliverableReady, boolean playerFirstExpiredAvailable,
                           boolean tierCanExpand, int hireReserveDays, int expandReserveDays,
                           boolean rivalCountdownExpired) {}

    public static List<Action> decide(Snapshot s) {
        // A player founded in our industry + territory and the countdown
        // ran out: we fold or get bought — we never out-compete a player.
        if (s.rivalCountdownExpired()) {
            return List.of(Action.WIND_DOWN);
        }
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
        if (s.deliverableReady()) actions.add(Action.DELIVER);
        if (s.playerFirstExpiredAvailable()) actions.add(Action.ACCEPT_CONTRACT);
        if (s.workers() < s.workerCap() && daysAffordable >= s.hireReserveDays()) actions.add(Action.HIRE);
        if (s.tierCanExpand() && daysAffordable >= s.expandReserveDays()) actions.add(Action.EXPAND);
        return List.copyOf(actions);
    }
}
