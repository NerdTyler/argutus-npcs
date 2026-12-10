package com.argutus.npcs.logic;

/**
 * Insurance mutuals (SPEC §91.2, NPCs 1.5.54 — design §17). Pure math:
 * risk-priced premiums (lobbying/coup exposure priced in), solvency /
 * reserve ratio, payout partiality on insolvency, government backstop
 * by type, fake-claim fraud. Non-profit charter variant (§11): the
 * manager owns mutual/policy books, staff and claims.
 */
public final class InsuranceMath {
    private InsuranceMath() {}

    public static final java.util.List<String> CLAIM_KINDS = java.util.List.of(
            "death", "war", "disaster", "collapse", "wage-arrears");

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** Mutual kind by government (design §17 table). */
    public static String mutualKind(String gov) {
        return switch (g(gov)) {
            case "fascist" -> "state insurer";
            case "collective" -> "universal pool";
            case "anarchist" -> "mutual aid";
            case "junta" -> "war-risk mutual";
            case "theocracy" -> "temple mutual";
            case "oligarchy" -> "market mutual";
            default -> "mutual";
        };
    }

    /**
     * Company risk score 0..1: scandals, seizure-risk, lobbying spend
     * and coup exposure all price in — insured companies take bigger
     * risks, so the mutual charges for them.
     */
    public static double companyRisk(int scandals, double seizureRisk, double lastLobbySpend,
                                     boolean coupExposure, double factionDanger) {
        double r = 0.1
                + Math.min(0.3, Math.max(0, scandals) * 0.08)
                + Math.min(0.2, Math.max(0, seizureRisk) * 0.03)
                + Math.min(0.2, Math.max(0, lastLobbySpend) / 2500.0)
                + (coupExposure ? 0.2 : 0)
                + clamp01(factionDanger) * 0.2;
        return r4(clamp01(r));
    }

    /** Daily premium for a coverage amount at a risk score. */
    public static double premium(double coverage, double risk, double baseRate) {
        return r2(Math.max(0, coverage) * Math.max(0, baseRate) * (0.5 + clamp01(risk) * 1.5));
    }

    /** Expected daily claims cost of a policy book (for solvency). */
    public static double expectedDailyClaims(double totalCoverage, double avgRisk, double claimRate) {
        return r2(Math.max(0, totalCoverage) * clamp01(avgRisk) * Math.max(0, claimRate));
    }

    /** Reserve ratio: treasury against a season of expected claims. >=1 solvent. */
    public static double reserveRatio(double treasury, double expectedDailyClaims, int seasonDays) {
        double need = Math.max(0, expectedDailyClaims) * Math.max(1, seasonDays);
        if (need <= 0) return 99.0;
        return r4(Math.max(0, treasury) / need);
    }

    public static boolean solvent(double reserveRatio, double minRatio) {
        return reserveRatio >= Math.max(0, minRatio);
    }

    /** Payout actually made: full when covered, pro-rata partial on insolvency (never negative, never minted). */
    public static double payout(double claimAmount, double treasury, double backstop) {
        double available = Math.max(0, treasury) + Math.max(0, backstop);
        return r2(Math.min(Math.max(0, claimAmount), available));
    }

    /**
     * Government backstop share of a shortfall by type: Fascist state
     * insurer and Collective universal pool cover fully, Republic
     * regulates reserves (partial, conditional), Anarchist none.
     */
    public static double backstopShare(String gov) {
        return switch (g(gov)) {
            case "fascist", "collective" -> 1.0;
            case "junta", "monarchy", "feudal", "theocracy" -> 0.6;
            case "republic", "technocracy" -> 0.5;
            case "oligarchy", "warband" -> 0.2;
            case "anarchist" -> 0.0;
            default -> 0.3;
        };
    }

    /** Claim amount by kind against coverage. */
    public static double claimAmount(String kind, double coverage) {
        double frac = switch (kind == null ? "" : kind.toLowerCase()) {
            case "collapse" -> 0.8;
            case "war" -> 0.6;
            case "death" -> 0.5;
            case "disaster" -> 0.45;
            case "wage-arrears" -> 0.3;
            default -> 0.4;
        };
        return r2(Math.max(0, coverage) * frac);
    }

    /** Fake-claim / director-extraction discovery chance; university audit quality raises it. */
    public static double fraudDiscoveryChance(String gov, double auditQuality, boolean espionageAttention) {
        double c = 0.03 + clamp01(auditQuality) * 0.08 + (espionageAttention ? 0.04 : 0);
        c += switch (g(gov)) {
            case "technocracy", "republic" -> 0.04; // reserve regulation / audit trail
            case "oligarchy" -> 0.01;
            case "anarchist" -> -0.01;
            default -> 0.0;
        };
        return r4(Math.max(0.001, Math.min(0.6, c)));
    }

    /** Insolvency scandal legitimacy cost, scaled by unpaid share. */
    public static double insolvencyLegitimacyCost(double claimAmount, double paidAmount, String gov) {
        if (claimAmount <= 0) return 0;
        double unpaidShare = clamp01(1.0 - Math.max(0, paidAmount) / claimAmount);
        double mult = switch (g(gov)) {
            case "fascist", "collective" -> 1.5; // the state promised
            case "republic" -> 1.2;
            case "anarchist" -> 0.3;             // mutual aid promised nothing
            default -> 1.0;
        };
        return r4((1.0 + unpaidShare * 4.0) * mult);
    }
}
