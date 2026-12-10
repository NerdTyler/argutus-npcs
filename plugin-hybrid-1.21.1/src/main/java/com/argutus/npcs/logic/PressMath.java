package com.argutus.npcs.logic;

/**
 * Press (SPEC §90.1, NPCs 1.5.53 — design §13). Pure math: outlet
 * reach/credibility, scandal/lobbying/relief/gov-act amplification
 * (reach x credibility, capped), burial by an owner's own paper,
 * rival-paper doubling, censorship by government type, advertising.
 * The manager owns the outlet books and moves coin/sympathy.
 */
public final class PressMath {
    private PressMath() {}

    public static final java.util.List<String> KINDS =
            java.util.List.of("company", "state", "church", "underground", "party", "workers");

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }

    /** Reader share of a faction an outlet of this kind plausibly reaches. */
    public static double baseReach(String kind, int citizens) {
        double scale = Math.min(1.0, Math.max(0, citizens) / 40.0); // small towns, small press
        double base = switch (kind == null ? "" : kind.toLowerCase()) {
            case "state" -> 0.70;
            case "company" -> 0.45;
            case "church" -> 0.50;
            case "workers" -> 0.55;
            case "party" -> 0.40;
            case "underground" -> 0.25;
            default -> 0.30;
        };
        return r4(clamp01(base * (0.4 + 0.6 * scale)));
    }

    /** One outlet's publishing weight: reach x credibility. */
    public static double weight(double reach, double credibility) {
        return r4(clamp01(reach) * clamp01(credibility));
    }

    /**
     * Amplification factor for a published effect. Independent weight
     * boosts up to maxBoost; a rival owner's weight counts rivalFactor
     * times ("hits twice"); the subject's own paper buries — factor
     * shrinks toward the burial floor, never to zero (word still leaks).
     */
    public static double amplificationFactor(double independentWeight, double ownWeight,
                                             double rivalWeight, double maxBoost,
                                             double rivalFactor, double burialFactor) {
        double boost = Math.min(Math.max(0, maxBoost),
                Math.max(0, independentWeight) + Math.max(0, rivalWeight) * Math.max(0, rivalFactor));
        double bury = Math.min(0.75, Math.max(0, ownWeight) * Math.max(0, burialFactor));
        return r4(Math.max(0.2, (1.0 + boost) * (1.0 - bury)));
    }

    /** Credibility drift: toward 0.5 daily; events move it in steps. */
    public static double credibilityAfter(double credibility, String event, double decayPerDay) {
        double c = clamp01(credibility);
        c += (0.5 - c) * clamp01(decayPerDay);
        if (event != null) c += switch (event.toLowerCase()) {
            case "burial-proven" -> -0.15;   // espionage proved the burial
            case "accurate-scandal" -> 0.03;
            case "censored" -> 0.05;         // underground pamphlets gain credibility
            case "bought-editor" -> -0.08;
            case "advertising" -> -0.01;
            default -> 0.0;
        };
        return r4(clamp01(c));
    }

    /** Reach drift toward the kind's base for the faction's size. */
    public static double reachAfter(double reach, String kind, int citizens, double rate) {
        double target = baseReach(kind, citizens);
        return r4(clamp01(reach + (target - reach) * clamp01(rate)));
    }

    /** Can this government censor this outlet kind? Republic never; Anarchist cannot. */
    public static boolean canCensor(String gov, String kind) {
        if (gov == null || kind == null) return false;
        String g = gov.toLowerCase(), k = kind.toLowerCase();
        return switch (g) {
            case "fascist", "junta" -> !k.equals("state");
            case "theocracy" -> k.equals("underground") || k.equals("party"); // heretical pamphlets are crime
            case "monarchy", "feudal" -> k.equals("underground");
            default -> false; // republic, collective, oligarchy (buys instead), technocracy, warband, anarchist
        };
    }

    /** Legitimacy cost of a censorship act; underground credibility is the backfire. */
    public static double censorshipLegitimacyCost(String gov, double outletWeight) {
        double base = switch (gov == null ? "" : gov.toLowerCase()) {
            case "fascist", "junta" -> 1.5;
            case "theocracy" -> 1.0;
            case "monarchy", "feudal" -> 2.0;
            default -> 3.0;
        };
        return r4(base * (0.5 + Math.max(0, outletWeight)));
    }

    /** State outlet kind a government natively charters ("" = none). */
    public static String nativeOutletKind(String gov) {
        if (gov == null) return "";
        return switch (gov.toLowerCase()) {
            case "fascist", "junta", "monarchy", "feudal", "technocracy", "warband" -> "state";
            case "collective" -> "workers";
            case "theocracy" -> "church";
            default -> ""; // republic/oligarchy/anarchist: press is private or pamphlet
        };
    }

    /** Underground pamphlets spring up where censorship lives. */
    public static boolean undergroundEligible(String gov, boolean censorshipActive, int citizens, int minCitizens) {
        if (citizens < minCitizens) return false;
        if (gov == null) return false;
        String g = gov.toLowerCase();
        if (g.equals("anarchist")) return true; // pamphlet wars, no censorship possible
        return censorshipActive && (g.equals("fascist") || g.equals("junta") || g.equals("theocracy"));
    }

    /** A rich company can found/keep a paper; barred Republics: company press IS corporate involvement. */
    public static boolean companyPaperEligible(double treasury, double threshold, String gov, boolean republicBarred) {
        if (treasury < threshold) return false;
        return !(republicBarred && gov != null && gov.equalsIgnoreCase("republic"));
    }

    /** Price to buy an outlet (editor retained): reach + credibility + treasury. */
    public static double buyPrice(double reach, double credibility, double treasury) {
        return Math.round((400 + clamp01(reach) * 1200 + clamp01(credibility) * 800
                + Math.max(0, treasury) * 0.5) * 100.0) / 100.0;
    }

    /** Advertising sympathy tick: sqrt spend scaled by the outlet, capped. */
    public static double advertisingEffect(double spend, double reach, double credibility, double cap) {
        if (spend <= 0) return 0;
        return r4(Math.min(Math.max(0, cap), Math.sqrt(spend) * 0.02 * (0.3 + weight(reach, credibility))));
    }

    /** Daily upkeep an outlet needs; unpaid outlets lose credibility (caller applies). */
    public static double dailyUpkeep(String kind, double reach) {
        double base = switch (kind == null ? "" : kind.toLowerCase()) {
            case "state", "workers" -> 20;
            case "company", "party" -> 15;
            case "church" -> 10;
            case "underground" -> 5;
            default -> 10;
        };
        return Math.round(base * (0.5 + clamp01(reach)) * 100.0) / 100.0;
    }
}
