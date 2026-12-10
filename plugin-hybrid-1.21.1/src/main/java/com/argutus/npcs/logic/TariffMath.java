package com.argutus.npcs.logic;

import java.util.List;

/**
 * Tariffs and embargoes (SPEC §92.2, NPCs 1.5.55 — design §20). Pure
 * math: rate bands by government, the tariff slice on foreign contract
 * income, ally preference, embargo, smuggling vs the named inspector,
 * exemption pricing, price-pain politics. The manager owns the policy
 * book and moves coin company -> faction treasury (conserved).
 */
public final class TariffMath {
    private TariffMath() {}

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** What the tariff is called here: tribute/tolls are the primitive forms. */
    public static String tariffName(String gov) {
        return switch (g(gov)) {
            case "warband" -> "tribute";
            case "feudal" -> "tolls";
            case "theocracy" -> "temple customs";
            case "collective" -> "collective levy";
            default -> "tariffs";
        };
    }

    /** Default rate a government starts with (share of foreign contract income). */
    public static double defaultRate(String gov) {
        return switch (g(gov)) {
            case "anarchist" -> 0.0;        // no state, no customs house
            case "oligarchy" -> 0.05;       // low rate, exemptions are the product
            case "republic" -> 0.10;
            case "collective" -> 0.15;
            case "fascist", "junta" -> 0.20;
            case "warband" -> 0.25;         // tribute
            case "feudal" -> 0.15;          // tolls
            case "monarchy" -> 0.12;
            case "theocracy" -> 0.12;
            case "technocracy" -> 0.08;
            default -> 0.10;
        };
    }

    /** Law band a rate must sit in. Republic: ballot/law band, narrow. */
    public static double[] rateBand(String gov) {
        return switch (g(gov)) {
            case "anarchist" -> new double[]{0, 0};
            case "republic" -> new double[]{0, 0.25};
            case "oligarchy" -> new double[]{0, 0.40};
            case "warband" -> new double[]{0.05, 0.60};
            default -> new double[]{0, 0.50};
        };
    }

    public static double clampRate(String gov, double rate) {
        double[] band = rateBand(gov);
        return r4(Math.max(band[0], Math.min(band[1], rate)));
    }

    /** Republic sets tariffs by ballot inside the law band; others decree. */
    public static boolean requiresBallot(String gov) {
        return g(gov).equals("republic") || g(gov).equals("collective");
    }

    /** Oligarchy sells exemptions; a Republic may not (equal law). */
    public static boolean exemptionsSold(String gov) {
        return switch (g(gov)) {
            case "oligarchy", "monarchy", "feudal", "warband", "fascist", "junta" -> true;
            default -> false;
        };
    }

    /** Exemption price: a season of expected tariff, scaled by company power. */
    public static double exemptionPrice(double rate, double companyTreasury, double seasonDays) {
        return r2(Math.max(100, clamp01(rate) * Math.max(0, companyTreasury) * 0.02
                * Math.max(1, seasonDays) / 30.0));
    }

    /**
     * Effective rate for one foreign company: embargo = 1.0 (full ban,
     * handled as refusal+smuggling by the caller), exemption = 0, ally
     * origin pays the preferential ally rate, else the headline rate.
     */
    public static double effectiveRate(double rate, double allyRate, boolean ally,
                                       boolean exempt, boolean embargoed) {
        if (embargoed) return 1.0;
        if (exempt) return 0;
        return clamp01(ally ? Math.min(rate, allyRate) : rate);
    }

    /** Tariff slice on a contract reward / income amount. */
    public static double tariffDue(double amount, double effectiveRate) {
        return r2(Math.max(0, amount) * clamp01(effectiveRate));
    }

    /**
     * Smuggling: an embargoed or heavily tariffed foreign firm may run
     * the goods anyway. Chance rises with the rate avoided; a bribed
     * inspector waves it through; otherwise the inspector's diligence
     * (1 - susceptibility) catches it.
     */
    public static double smuggleAttemptChance(double effectiveRate, boolean embargoed) {
        return r4(clamp01((embargoed ? 0.35 : 0.05) + clamp01(effectiveRate) * 0.8));
    }

    public static double smuggleCatchChance(double inspectorSusceptibility, boolean inspectorBribed) {
        if (inspectorBribed) return 0.02;
        return r4(0.25 + (1.0 - clamp01(inspectorSusceptibility)) * 0.55);
    }

    /** Fine on a caught smuggler: multiple of the tariff evaded, capped. */
    public static double smuggleFine(double evaded, double multiplier, double cap) {
        return r2(Math.min(Math.max(0, cap), Math.max(50, Math.max(0, evaded) * Math.max(1, multiplier))));
    }

    /**
     * Price pain: citizens feel tariffs on foreign goods. Legitimacy /
     * sympathy pressure per day, scaled by rate and foreign presence;
     * the press amplifies it in the manager. Protectionist governments
     * (Fascist/Warband) wear it as virtue.
     */
    public static double pricePain(String gov, double rate, int foreignCompanies) {
        if (foreignCompanies <= 0 || rate <= 0) return 0;
        double base = Math.min(0.5, rate * 1.5) * Math.min(1.0, foreignCompanies / 3.0);
        double mult = switch (g(gov)) {
            case "fascist", "warband", "junta" -> 0.3;
            case "republic", "oligarchy" -> 1.2;   // consumers vote / merchants complain
            default -> 1.0;
        };
        return r4(base * mult);
    }

    /** A rate this high makes hosted foreign firms lobby / relocate (exit adjacency). */
    public static boolean exitPressure(double rate, double threshold) {
        return rate >= threshold;
    }

    public static final List<String> POLICY_ACTS = List.of(
            "set", "ally-set", "embargo-industry", "embargo-faction",
            "lift-embargo", "exempt", "propose");
}
