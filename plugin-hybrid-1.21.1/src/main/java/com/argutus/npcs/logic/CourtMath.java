package com.argutus.npcs.logic;

/**
 * Courts and judges (SPEC §91.1, NPCs 1.5.54 — design §16). Pure math:
 * court flavour by government, hearing speed, verdict probability
 * (evidence, regime bias, precedent, bribed judge), fines, appeals,
 * legitimacy. The manager owns judge/case books and moves coin.
 */
public final class CourtMath {
    private CourtMath() {}

    public static final java.util.List<String> CASE_KINDS = java.util.List.of(
            "crime", "fraud", "bribery", "contract-dispute", "antitrust", "defamation");

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** Court flavour per government type (design §16 table). */
    public static String courtKind(String gov) {
        return switch (g(gov)) {
            case "republic" -> "independent court";
            case "fascist", "junta" -> "regime court";
            case "monarchy" -> "royal justice";
            case "feudal" -> "lord's court";
            case "theocracy" -> "temple court";
            case "collective" -> "people's tribunal";
            case "technocracy" -> "evidence tribunal";
            case "oligarchy" -> "market court";
            case "warband", "anarchist" -> "arbitration";
            default -> "court";
        };
    }

    /** Base credibility of the bench: independent/evidence courts trusted, regime courts not. */
    public static double baseCredibility(String gov) {
        return switch (g(gov)) {
            case "republic" -> 0.8;
            case "technocracy" -> 0.85;
            case "collective" -> 0.6;
            case "monarchy", "feudal", "theocracy" -> 0.55;
            case "oligarchy" -> 0.4;      // justice is a market
            case "fascist", "junta" -> 0.3; // fast, predictable, low credibility
            case "warband", "anarchist" -> 0.35; // strength/reputation only
            default -> 0.5;
        };
    }

    /** Days from filing to hearing: regime courts fast, independent courts deliberate. */
    public static int hearingDelayDays(String gov) {
        return switch (g(gov)) {
            case "fascist", "junta" -> 1;
            case "warband", "anarchist", "feudal" -> 1;
            case "oligarchy", "monarchy", "theocracy", "collective" -> 2;
            case "republic", "technocracy" -> 3;
            default -> 2;
        };
    }

    /**
     * Guilty probability. Evidence (0..1) is the spine; Technocracy
     * weights it double, regime courts add a state bias, a binding
     * precedent of the same kind pushes toward its verdict, and a
     * bribed judge (court-ruling favour) collapses the case.
     * precedent: +1 prior guilty, -1 prior acquittal, 0 none/expired.
     */
    public static double guiltyChance(double evidence, String gov, int precedent,
                                      boolean judgeBribed, double judgeSusceptibility) {
        if (judgeBribed) return r4(clamp01(0.05 * (1.0 - clamp01(judgeSusceptibility))));
        double e = clamp01(evidence);
        double c = switch (g(gov)) {
            case "technocracy" -> 0.05 + e * 0.9;          // evidence-weighted
            case "fascist", "junta" -> 0.35 + e * 0.55;    // regime instrument
            case "oligarchy" -> 0.15 + e * 0.6;            // market: coin talks elsewhere
            case "warband", "anarchist" -> 0.25 + e * 0.5; // reputation/strength
            case "theocracy" -> 0.2 + e * 0.65;
            default -> 0.1 + e * 0.75;
        };
        if (precedent > 0) c += 0.15;
        else if (precedent < 0) c -= 0.15;
        return r4(Math.max(0.02, Math.min(0.98, c)));
    }

    /** Fine on a guilty verdict, scaled by kind and evidence; capped by caller config. */
    public static double fine(String kind, double evidence, double cap) {
        double base = switch (kind == null ? "" : kind.toLowerCase()) {
            case "antitrust" -> 1500;
            case "bribery", "fraud" -> 800;
            case "contract-dispute" -> 500;
            case "defamation" -> 300;
            default -> 400; // crime
        };
        return r2(Math.min(Math.max(0, cap), base * (0.5 + clamp01(evidence))));
    }

    /** Appeal allowed where the type allows a higher seat. */
    public static boolean appealAllowed(String gov) {
        return switch (g(gov)) {
            case "republic", "technocracy", "collective", "monarchy", "oligarchy", "theocracy" -> true;
            default -> false; // fascist/junta/feudal/warband/anarchist: the word stands
        };
    }

    /** Appeal flip chance: credible benches rarely reverse; market courts reverse for coin. */
    public static double appealFlipChance(String gov, double credibility) {
        double base = switch (g(gov)) {
            case "oligarchy" -> 0.45;
            case "collective", "theocracy", "monarchy" -> 0.3;
            case "republic", "technocracy" -> 0.2;
            default -> 0.0;
        };
        return r4(clamp01(base * (1.2 - clamp01(credibility))));
    }

    /** Can the government remove the judge? Republic judicial independence: no. */
    public static boolean canRemoveJudge(String gov) {
        return !g(gov).equals("republic") && !g(gov).equals("technocracy");
    }

    /** Legitimacy cost of trying to remove a judge (Republic: dear; regime: free). */
    public static double removalLegitimacyCost(String gov) {
        return switch (g(gov)) {
            case "republic" -> 4.0;
            case "technocracy" -> 2.5;
            case "collective", "monarchy", "feudal", "theocracy" -> 1.0;
            default -> 0.0;
        };
    }

    /** Legitimacy delta of a verdict: credible guilty verdicts restore, regime verdicts cost. */
    public static double verdictLegitimacy(String gov, boolean guilty, double credibility) {
        double cred = clamp01(credibility);
        if (!guilty) return r4(cred * 0.5 - 0.1);
        return switch (g(gov)) {
            case "fascist", "junta" -> -0.5; // predictable purge, nobody believes it
            case "oligarchy" -> -0.2;
            default -> r4(cred * 1.0);
        };
    }

    /** Evidence strength by case source. */
    public static double evidenceFor(String kind, boolean documented) {
        double base = switch (kind == null ? "" : kind.toLowerCase()) {
            case "bribery", "fraud" -> 0.75;   // exposure/audit already happened
            case "crime" -> 0.6;
            case "antitrust" -> 0.55;
            case "contract-dispute" -> 0.5;
            case "defamation" -> 0.35;
            default -> 0.5;
        };
        return r4(clamp01(base + (documented ? 0.2 : 0)));
    }
}
