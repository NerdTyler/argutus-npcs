package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Citizen investing arithmetic (Companies SPEC 19.15). Pure - no
 * Bukkit. The strategy is deliberately the simplest one that is
 * safe, stated plainly so the balance audit can attack it: a
 * citizen invests only the part of their purse ABOVE a savings
 * threshold they keep back whole, only a fraction of that excess
 * per day, and only at the published close price. Companies
 * enforces the real charge (price + spread against the purse
 * itself); this math only SIZES the attempt, so a stale spread
 * mirror here can under-size a purchase, never overdraw a purse.
 */
public final class CitizenInvestMath {

    private CitizenInvestMath() {
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** Savings above the keep-back threshold. The threshold itself is never invested. */
    public static double excess(double purse, double threshold) {
        return round2(Math.max(0, purse - Math.max(0, threshold)));
    }

    /** What a citizen may spend on shares today: a fraction of the EXCESS only. */
    public static double investBudget(double purse, double threshold, double fractionOfExcess) {
        double f = Math.max(0, Math.min(1, fractionOfExcess));
        return round2(excess(purse, threshold) * f);
    }

    /** Whole shares a budget buys at the close price, spread included (mirrors Companies' buy quote). */
    public static int sharesFor(double budget, double price, double spreadPercent) {
        if (budget <= 0 || price <= 0) {
            return 0;
        }
        double perShare = price * (1 + Math.max(0, spreadPercent) / 100.0);
        return (int) Math.floor(budget / perShare + 1e-9);
    }

    /**
     * Target order: fewest shares held first (a citizen builds a
     * small diversified book over days instead of piling into one
     * listing), ties broken by company id so the choice is
     * deterministic and auditable - no dice in the market.
     */
    public static List<UUID> targetOrder(List<UUID> listed, Map<UUID, Integer> held) {
        List<UUID> out = new ArrayList<>(listed);
        out.sort(Comparator.comparingInt((UUID id) -> Math.max(0, held.getOrDefault(id, 0)))
                .thenComparing(UUID::toString));
        return out;
    }
}
