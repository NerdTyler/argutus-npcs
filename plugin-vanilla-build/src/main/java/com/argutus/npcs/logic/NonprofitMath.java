package com.argutus.npcs.logic;

import java.util.List;

/**
 * Non-profits (SPEC §89.11, NPCs 1.5.51 — Tyler's order 2026-12-10).
 * Pure math: missions, mission-spend ratio bands, surplus ceiling,
 * verified-output legitimacy, per-government flavour. A non-profit
 * cannot distribute profit; extraction is fraud on the §89.9 rails.
 */
public final class NonprofitMath {
    private NonprofitMath() {}

    public static final List<String> MISSIONS = List.of(
            "relief-kitchen", "orphanage", "hospital-fund", "veterans-aid",
            "temple-charity", "mutual-aid", "scholarship-fund");

    public static boolean knownMission(String id) {
        return id != null && MISSIONS.contains(id.toLowerCase());
    }

    public static String missionName(String id) {
        if (id == null) return "charity";
        return switch (id.toLowerCase()) {
            case "relief-kitchen" -> "relief kitchen";
            case "orphanage" -> "orphanage";
            case "hospital-fund" -> "hospital fund";
            case "veterans-aid" -> "veterans' aid";
            case "temple-charity" -> "temple charity";
            case "mutual-aid" -> "mutual-aid society";
            case "scholarship-fund" -> "scholarship fund";
            default -> id;
        };
    }

    /** Mission share of spend 0..1; no spend reads as compliant (nothing extracted). */
    public static double missionRatio(double missionSpend, double overheadSpend) {
        double total = Math.max(0, missionSpend) + Math.max(0, overheadSpend);
        if (total <= 0) return 1.0;
        return Math.round(Math.max(0, missionSpend) / total * 10000.0) / 10000.0;
    }

    /** Ratio band: 2 healthy, 1 review, 0 fraud-suspect. */
    public static int ratioBand(double ratio, double healthyMin, double reviewMin) {
        if (ratio >= healthyMin) return 2;
        if (ratio >= reviewMin) return 1;
        return 0;
    }

    /** Surplus above the ceiling that must go to mission before charter review. */
    public static double surplusAboveCeiling(double treasury, double ceiling) {
        return Math.max(0, treasury - Math.max(0, ceiling));
    }

    /** Daily mission spend: capped slice of treasury, surplus forced out faster. */
    public static double dailyMissionSpend(double treasury, double percentCap, double flatCap, double ceiling) {
        if (treasury <= 0) return 0;
        double spend = Math.min(treasury * Math.max(0, percentCap), Math.max(0, flatCap));
        double surplus = surplusAboveCeiling(treasury, ceiling);
        spend = Math.max(spend, Math.min(surplus, Math.max(0, flatCap) * 2));
        return Math.round(Math.min(treasury, spend) * 100.0) / 100.0;
    }

    /** Verified mission output -> legitimacy gain (diminishing, capped). */
    public static double legitimacyFromOutput(double missionSpend, double perSqrtCoin, double cap) {
        if (missionSpend <= 0) return 0;
        return Math.round(Math.min(Math.max(0, cap), Math.sqrt(missionSpend) * Math.max(0, perSqrtCoin)) * 100.0) / 100.0;
    }

    /** Per-government flavour multiplier on mission effect/founding welcome. */
    public static double govModifier(String hostGov, String mission) {
        if (hostGov == null) return 1.0;
        return switch (hostGov.toLowerCase()) {
            case "collective", "theocracy" -> 1.4;
            case "republic" -> 1.2;                       // tax-free charter under law
            case "anarchist" -> 1.3;                      // mutual aid is the welfare
            case "monarchy", "feudal" -> 1.1;             // patronage charities
            case "oligarchy" -> 0.9;                      // reputation laundry — audit teeth
            case "technocracy" -> 1.0;                    // audited metrics
            case "junta" -> "veterans-aid".equalsIgnoreCase(mission == null ? "" : mission) ? 1.3 : 0.6;
            case "fascist" -> 0.4;                        // absorbed or banned
            case "warband" -> "veterans-aid".equalsIgnoreCase(mission == null ? "" : mission) ? 1.1 : 0.7;
            default -> 1.0;
        };
    }

    /** Fraud discovery chance when the ratio band is bad; audit cultures catch more. */
    public static double fraudDiscoveryChance(int ratioBand, String hostGov, boolean espionageAttention) {
        if (ratioBand >= 2) return 0.005;
        double c = ratioBand == 1 ? 0.03 : 0.10;
        if (hostGov != null && (hostGov.equalsIgnoreCase("technocracy") || hostGov.equalsIgnoreCase("oligarchy"))) c += 0.04;
        if (espionageAttention) c += 0.05;
        return Math.round(Math.min(0.6, c) * 10000.0) / 10000.0;
    }
}
