package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Company influence on government type (SPEC §89, NPCs 1.5.51 —
 * Tyler's order 2026-12-10). Pure math: climate preference, lobbying
 * spend with diminishing returns and the aggregate 40% cap,
 * per-government modifiers, company power measure, referendum
 * threshold, legitimacy factors. The manager gathers facts and
 * moves coin/sympathy; the same facts always decide the same.
 *
 * Climate defaults mirror Companies' ClimateTable SPEC defaults;
 * config weights shape the preference, never the climate itself.
 */
public final class CompanyInfluenceMath {
    private CompanyInfluenceMath() {}

    public record Climate(boolean charterRequired, double taxRate, double upkeepSubsidy,
                          double contractRate, double tributePerClaim, double claimCostFactor,
                          double faithPremium, double crewAmp, boolean seizuresAllowed) {}

    public static final List<String> GOVERNMENTS = List.of(
            "fascist", "monarchy", "junta", "theocracy", "feudal", "warband",
            "technocracy", "republic", "collective", "oligarchy", "anarchist");

    public static Map<String, Climate> defaultClimates() {
        Map<String, Climate> m = new LinkedHashMap<>();
        m.put("fascist",     new Climate(true,  0.10, 0.5,  0.8,  0, 1.0, 0,    1.0, true));
        m.put("monarchy",    new Climate(true,  0.05, 0,    1.0,  0, 1.0, 0,    1.0, true));
        m.put("junta",       new Climate(false, 0.05, 0,    1.25, 0, 1.0, 0,    1.0, true));
        m.put("theocracy",   new Climate(false, 0.05, 0,    1.0,  0, 1.0, 0.10, 1.0, true));
        m.put("feudal",      new Climate(false, 0.05, 0.25, 1.0,  0, 0.5, 0,    1.0, true));
        m.put("warband",     new Climate(false, 0,    0,    1.0,  1, 1.0, 0,    1.0, true));
        m.put("technocracy", new Climate(false, 0.05, 0,    1.0,  0, 1.0, 0,    1.0, true));
        m.put("republic",    new Climate(false, 0.05, 0,    1.0,  0, 1.0, 0,    1.0, false));
        m.put("collective",  new Climate(false, 0.05, 0,    1.0,  0, 1.0, 0,    1.5, true));
        m.put("oligarchy",   new Climate(false, 0.01, 0,    1.0,  0, 1.0, 0,    1.0, true));
        m.put("anarchist",   new Climate(false, 0,    0,    1.0,  0, 1.0, 0,    1.0, false));
        return m;
    }

    /** How much an industry lives on state contracts (contract-rate weight). */
    public static double contractWeight(String industry) {
        if (industry == null) return 1.0;
        return switch (industry.toLowerCase()) {
            case "miner", "digger", "woodcutter" -> 1.5;   // state works buy bulk material
            case "hunter", "fisher", "farmer", "bakery" -> 0.7;
            default -> 1.0;
        };
    }

    /** Preference score for one climate; higher is better for the company. */
    public static double climateScore(Climate c, String industry, double seizureAversion) {
        double s = 0;
        s -= c.taxRate() * 4.0;
        s += c.upkeepSubsidy() * 0.6;
        s += (c.contractRate() - 1.0) * contractWeight(industry) * 1.2;
        s -= c.tributePerClaim() * 0.05;
        s += (1.0 - c.claimCostFactor()) * 0.4;
        s += c.faithPremium() * 0.5;
        s += (c.crewAmp() - 1.0) * 0.8;
        if (c.charterRequired()) s -= 0.15;
        if (c.seizuresAllowed()) s -= Math.max(0, seizureAversion);
        return Math.round(s * 10000.0) / 10000.0;
    }

    /** The company's preferred government; deterministic tie-break by GOVERNMENTS order. */
    public static String preferredGovernment(Map<String, Climate> climates, String industry, double seizureAversion) {
        String best = "republic"; double bestScore = Double.NEGATIVE_INFINITY;
        for (String gov : GOVERNMENTS) {
            Climate c = climates.get(gov);
            if (c == null) continue;
            double s = climateScore(c, industry, seizureAversion);
            if (s > bestScore) { bestScore = s; best = gov; }
        }
        return best;
    }

    /**
     * Daily lobbying spend: capped slice of treasury above the reserve
     * floor — lobbying never starves payroll. 0 when at/under reserve.
     */
    public static double dailySpend(double treasury, double reserveFloor, double percentCap, double flatCap) {
        double above = treasury - Math.max(0, reserveFloor);
        if (above <= 0) return 0;
        double spend = Math.min(above * Math.max(0, percentCap), Math.max(0, flatCap));
        return Math.round(spend * 100.0) / 100.0;
    }

    /** Sympathy points bought by a spend: diminishing returns (sqrt), hard per-company cap. */
    public static double sympathyFromSpend(double spend, double pointsPerSqrtCoin, double perCompanyCap) {
        if (spend <= 0) return 0;
        double pts = Math.sqrt(spend) * Math.max(0, pointsPerSqrtCoin);
        return Math.round(Math.min(Math.max(0, perCompanyCap), pts) * 10000.0) / 10000.0;
    }

    /**
     * Aggregate cap: companies together move at most shareCap (default
     * 40%) of a day's total sympathy movement. citizenDelta is the
     * day's non-company movement; returns the allowed company total.
     */
    public static double aggregateAllowance(double citizenDelta, double shareCap, double floorPoints) {
        double share = Math.max(0, Math.min(0.95, shareCap));
        double byShare = share <= 0 ? 0 : Math.abs(citizenDelta) * share / (1.0 - share);
        return Math.round(Math.max(Math.max(0, floorPoints), byShare) * 10000.0) / 10000.0;
    }

    /** Scale a set of company deltas down proportionally to fit the allowance. */
    public static double scaleToAllowance(double totalWanted, double allowance) {
        if (totalWanted <= 0) return 0;
        return Math.min(1.0, Math.max(0, allowance) / totalWanted);
    }

    /**
     * Per-government lobbying effectiveness multiplier (§89 counterplay):
     * Oligarchy cheapest, Collective halved with a floor voice handled by
     * the caller, Monarchy/Feudal patronage-shaped (open lobbying half),
     * Theocracy reduced when the target is faith-hostile (anarchist/
     * collective), Technocracy scales a little with CEO level, Warband
     * only tribute toward itself works, Anarchist no state to influence.
     */
    public static double govModifier(String hostGov, String targetGov, int ceoLevel, boolean donationRail) {
        if (hostGov == null) return 0;
        String h = hostGov.toLowerCase(), t = targetGov == null ? "" : targetGov.toLowerCase();
        return switch (h) {
            case "anarchist" -> 0.0;
            case "oligarchy" -> 1.5;
            case "republic" -> 1.0;
            case "collective" -> 0.5;
            case "monarchy", "feudal" -> donationRail ? 2.0 : 0.5;
            case "theocracy" -> (t.equals("anarchist") || t.equals("collective")) ? 0.4 : 0.9;
            case "technocracy" -> 0.9 + Math.min(0.4, Math.max(0, ceoLevel) * 0.02);
            case "warband" -> t.equals("warband") ? 1.2 : 0.2;
            case "fascist", "junta" -> t.equals(h) ? 1.2 : 0.7;
            default -> 1.0;
        };
    }

    /** Lobbying against Fascist/Junta accrues seizure-risk; for them, none. */
    public static double seizureRiskGain(String hostGov, String targetGov, double spend) {
        if (hostGov == null || targetGov == null) return 0;
        String h = hostGov.toLowerCase();
        if (!(h.equals("fascist") || h.equals("junta"))) return 0;
        if (targetGov.equalsIgnoreCase(h)) return 0;
        return Math.round(Math.min(5.0, Math.sqrt(Math.max(0, spend)) * 0.1) * 100.0) / 100.0;
    }

    /** Company power measure (§89.7): treasury + workers + claims + contract volume, weighted. */
    public static double power(double treasury, int workers, int claims, double contractVolume) {
        return Math.round((Math.max(0, treasury)
                + Math.max(0, workers) * 150.0
                + Math.max(0, claims) * 400.0
                + Math.max(0, contractVolume) * 0.5) * 100.0) / 100.0;
    }

    /** Power band relative to faction treasury: 0 negligible, 1 notable, 2 major, 3 dominant. */
    public static int powerBand(double companyPower, double factionTreasury) {
        double base = Math.max(1000.0, factionTreasury);
        double ratio = companyPower / base;
        if (ratio >= 2.0) return 3;
        if (ratio >= 0.75) return 2;
        if (ratio >= 0.25) return 1;
        return 0;
    }

    /** Election governments where a player company may force a referendum in a player faction. */
    public static boolean electionGovernment(String gov) {
        return gov != null && (gov.equalsIgnoreCase("republic")
                || gov.equalsIgnoreCase("collective") || gov.equalsIgnoreCase("oligarchy"));
    }

    /**
     * Company-forced referendum gate: sympathy at PRESSURE (≥40) with the
     * company a material contributor, cooldown clear, and either an NPC
     * faction or (player company + election government). NPC companies
     * are pressure-only in player factions.
     */
    public static boolean referendumEligible(double sympathyPercent, double companyShareOfMovement,
                                             boolean playerCompany, boolean playerFaction, String hostGov,
                                             long daysSinceLastCompanyReferendum, long cooldownDays,
                                             boolean republicBarred) {
        if (sympathyPercent < 40.0) return false;
        if (companyShareOfMovement < 0.25) return false;
        if (daysSinceLastCompanyReferendum < cooldownDays) return false;
        if (republicBarred && hostGov != null && hostGov.equalsIgnoreCase("republic")) return false;
        if (!playerFaction) return true;
        return playerCompany && electionGovernment(hostGov);
    }

    /** Legitimacy prices influence: high legitimacy slows anti-regime lobbying, low speeds it. */
    public static double legitimacySympathyFactor(double legitimacy, boolean againstIncumbent) {
        double l = Math.max(0, Math.min(100, legitimacy));
        if (!againstIncumbent) return 1.0;
        return Math.round((1.3 - l / 100.0 * 0.6) * 10000.0) / 10000.0; // 1.3 at 0, 0.7 at 100
    }

    /** Spend tier word for annals/panel (never exact coin). */
    public static String spendTier(double spend) {
        if (spend >= 500) return "heavy";
        if (spend >= 150) return "serious";
        if (spend >= 40) return "modest";
        return "token";
    }
}
