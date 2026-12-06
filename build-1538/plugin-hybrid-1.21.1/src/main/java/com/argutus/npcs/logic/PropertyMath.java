package com.argutus.npcs.logic;

import java.util.Map;

/**
 * Player property & development investment (SPEC §52, NPCs
 * 1.5.15) — the pure math: home-unit counts, appraisal over a
 * §50-priced bill, the citizen willing-seller verdict, escrow
 * draws, position shares, rent-pool payouts under the ROI cap,
 * and pro-rata refunds.
 *
 * Bukkit-free: bills are item→qty maps, prices are item→unit
 * price maps (the caller resolves them through the §50 price
 * layer: live market → snapshot shadow → flat), money is doubles.
 */
public final class PropertyMath {
    private PropertyMath() {}

    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ units & appraisal

    /**
     * Home units a completed project adds — exactly bedCapacityOf's per-project
     * beds (CITIZEN_HOUSE +2, HUT +2). §68 (1.5.34): APARTMENT_BLOCK +6 (its
     * bedCapacityOf term), RULERS_SEAT 1 — the ruler's RESERVED unit
     * (PropertyData marks it; it is a §52 unit but NOT a bed: bedCapacityOf
     * carries no seat term, and the reserved unit never lists/sells/rents).
     * Every other template adds none.
     */
    public static int unitsForTemplate(String template) {
        return switch (template == null ? "" : template) {
            case "CITIZEN_HOUSE", "HUT" -> 2;
            case "APARTMENT_BLOCK" -> 6;
            case "RULERS_SEAT" -> 1;
            default -> 0;
        };
    }

    /** Appraisal of ONE unit: the project's material bill priced per unit, divided by the project's units. */
    public static double appraisal(Map<String, Integer> bill, Map<String, Double> unitPrices, int units) {
        if (bill == null || units <= 0) return 0;
        double total = 0;
        for (var e : bill.entrySet()) {
            total += Math.max(0, e.getValue()) * Math.max(0, unitPrices.getOrDefault(e.getKey(), 0.0));
        }
        return total / units;
    }

    // ------------------------------------------------------------ willing sellers

    /**
     * The citizen willing-seller verdict, evaluated at the daily
     * cycle: a purse below the threshold sells; otherwise a town
     * with spare bed capacity sells on the seeded daily roll.
     * The boundary is strict — a purse AT the threshold is not poor.
     */
    public static boolean willingSeller(double purse, double threshold, boolean spareBeds, double roll, double chance) {
        if (purse < threshold) return true;
        return spareBeds && roll < chance;
    }

    /** A deterministic roll in [0,1) from a string seed (citizen id + day) — the codebase's seeded-roll style, no RNG state. */
    public static double seededRoll(String seed) {
        return ((seed == null ? 0 : seed.hashCode()) & 0x7fffffff) % 10_000 / 10_000.0;
    }

    // ------------------------------------------------------------ escrow

    /** How much of a contract's cost the escrow balance covers FIRST, before any treasury withdrawal. */
    public static double escrowDraw(double balance, double cost) {
        return Math.min(Math.max(0, balance), Math.max(0, cost));
    }

    /** Funded fraction of a project's target (can exceed 1 when overfunded). */
    public static double fundedFraction(double totalContributed, double target) {
        return target <= 0 ? 0 : Math.max(0, totalContributed) / target;
    }

    /** The positions' total share of an asset's income: the funded fraction, capped at the max share (default 0.49). */
    public static double incomeShareTotal(double totalContributed, double target, double maxShare) {
        return Math.min(fundedFraction(totalContributed, target), Math.max(0, maxShare));
    }

    /** One contributor's share of asset income: the total share weighted by their slice of the escrow. */
    public static double positionShare(double contribution, double totalContributed, double incomeShareTotal) {
        if (totalContributed <= 0) return 0;
        return incomeShareTotal * (Math.max(0, contribution) / totalContributed);
    }

    // ------------------------------------------------------------ rent & retirement

    /**
     * Payouts from one project's rent pool across its positions:
     * each position earns pool × its share, capped at the room
     * left under its ROI line (principal × roiMult − already
     * returned). Whatever the caps hold back stays with the
     * treasury — the pool split never invents money.
     */
    public static double[] rentPayouts(double pool, double[] shares, double[] principals, double[] returned, double roiMult) {
        double[] out = new double[shares.length];
        for (int i = 0; i < shares.length; i++) {
            double room = Math.max(0, principals[i] * roiMult - returned[i]);
            out[i] = Math.min(Math.max(0, pool) * Math.max(0, shares[i]), room);
        }
        return out;
    }

    /** A position retires when its total returned reaches the ROI cap line. */
    public static boolean retired(double principal, double totalReturned, double roiMult) {
        return principal > 0 && totalReturned + EPS >= principal * roiMult;
    }

    /** The rent a tenant actually pays: the daily rate, capped at what the purse holds (partial payment, no debt). */
    public static double rentDue(double purse, double rentPerDay) {
        return Math.min(Math.max(0, purse), Math.max(0, rentPerDay));
    }

    // ------------------------------------------------------------ dissolution

    /** Split an amount pro-rata across weights (dissolution refunds); zero weights split nothing. */
    public static double[] prorata(double amount, double[] weights) {
        double[] out = new double[weights.length];
        double total = 0;
        for (double w : weights) total += Math.max(0, w);
        if (total <= 0 || amount <= 0) return out;
        for (int i = 0; i < weights.length; i++) out[i] = amount * Math.max(0, weights[i]) / total;
        return out;
    }
}
