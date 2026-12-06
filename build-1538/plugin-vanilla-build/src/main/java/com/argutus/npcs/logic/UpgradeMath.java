package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Transport expansion math (SPEC §24.7/§24.8): extensions and upgrades
 * pay the DIFFERENCE bill only — widening pays for the added width,
 * a tunnel→subway conversion pays rails + stations and never re-pays
 * the bore. Pure logic, tested.
 */
public final class UpgradeMath {
    private UpgradeMath() {}

    private static Map<String, Integer> delta(Map<String, Integer> target, Map<String, Integer> existing) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : target.entrySet()) {
            int d = e.getValue() - existing.getOrDefault(e.getKey(), 0);
            if (d > 0) out.put(e.getKey(), d);
        }
        return out;
    }

    /** Road widening: deck material for the added width only. */
    public static Map<String, Integer> roadWidenBill(int length, int fromWidth, int toWidth, String surfaceMaterial) {
        Map<String, Integer> out = new LinkedHashMap<>();
        int added = Math.max(0, toWidth - fromWidth);
        if (added > 0 && length > 0) out.put(surfaceMaterial == null ? "GRAVEL" : surfaceMaterial, length * added);
        return out;
    }

    /** Road surface upgrade: the new surface layer only (the old surface is the base). */
    public static Map<String, Integer> roadSurfaceBill(int length, int width, String newSurfaceMaterial) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (length > 0) out.put(newSurfaceMaterial == null ? "STONE_BRICKS" : newSurfaceMaterial, length * Math.max(1, width));
        return out;
    }

    /** Lighting add-on for any mode. */
    public static Map<String, Integer> lightingBill(int length) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (length > 0) out.put("TORCH", Math.max(1, length / 8));
        return out;
    }

    /** Tunnel widening: extra lining/supports for the bigger bore — the spoil of the new cut is produced, not billed. */
    public static Map<String, Integer> tunnelWidenBill(int length, int fromW, int fromH, int toW, int toH) {
        var before = TransportMath.tunnelBill(length, fromW, fromH);
        var after = TransportMath.tunnelBill(length, toW, toH);
        // Lining scales with perimeter growth; approximate via cross-section area ratio on the stone line.
        Map<String, Integer> out = new LinkedHashMap<>();
        double ratio = ((double) Math.max(1, toW) * Math.max(1, toH)) / (Math.max(1, fromW) * Math.max(1, fromH));
        for (var e : after.entrySet()) {
            int scaled = (int) Math.ceil(e.getValue() * Math.max(0, ratio - 1.0));
            if (scaled > 0) out.put(e.getKey(), scaled);
        }
        return out;
    }

    /**
     * Tunnel → subway conversion: rails + stations ONLY. The bore is
     * already dug — it is never re-paid (the intended growth path).
     */
    public static Map<String, Integer> tunnelToSubwayBill(int length, int stationCount) {
        Map<String, Integer> out = new LinkedHashMap<>();
        var full = TransportMath.subwayBill(length, 2, 3);
        var bore = TransportMath.tunnelBill(length, 2, 3);
        out.putAll(delta(full, bore));
        if (stationCount > 0) {
            out.merge("STONE_BRICKS", stationCount * 120, Integer::sum); // station entrances, government-styled
            out.merge("OAK_PLANKS", stationCount * 40, Integer::sum);
            out.merge("GLASS", stationCount * 16, Integer::sum);
        }
        return out;
    }

    /** Grade during works: temporarily reduced, route stays open by default (config closes it). */
    public static int gradeDuringWorks(int currentGrade) {
        return Math.max(0, currentGrade - 1);
    }

    /** An extension inherits the parent route's operator — it is the same route, longer. */
    public static boolean extensionInheritsOperator() { return true; }

    // ---------- infrastructure requests (SPEC §24.8) ----------

    /** Escrow refund on expiry: everything not yet spent returns to the requester. */
    public static double escrowRefund(double escrowed, double spent) {
        return Math.max(0, Math.round((escrowed - Math.max(0, spent)) * 100.0) / 100.0);
    }

    /** Extension cost-share: who pays what of the extension build bill. Returns {requesterPays, ownerPays}. */
    public static double[] costShare(double totalCost, double requesterSharePercent) {
        double pct = Math.max(0, Math.min(100, requesterSharePercent)) / 100.0;
        double req = Math.round(totalCost * pct * 100.0) / 100.0;
        return new double[]{req, Math.round((totalCost - req) * 100.0) / 100.0};
    }

    /** Fare split on an extended segment between route owner and requester. Returns {ownerGets, requesterGets}. */
    public static double[] fareSplit(double fareRevenue, double ownerSharePercent) {
        double pct = Math.max(0, Math.min(100, ownerSharePercent)) / 100.0;
        double owner = Math.round(fareRevenue * pct * 100.0) / 100.0;
        return new double[]{owner, Math.round((fareRevenue - owner) * 100.0) / 100.0};
    }

    /** Transit revocation refund: prepaid access fees return pro-rata for the unused period. */
    public static double transitRefund(double prepaidFee, long periodMillis, long usedMillis) {
        if (periodMillis <= 0) return 0;
        double unused = Math.max(0, periodMillis - Math.max(0, usedMillis)) / (double) periodMillis;
        return Math.round(prepaidFee * unused * 100.0) / 100.0;
    }

    /** War closure owes NO refund (SPEC §24.6): transit suspends, prepaid stays with the owner. */
    public static double transitRefundOnWarClosure(double prepaidFee, long periodMillis, long usedMillis) {
        return 0.0;
    }
}
