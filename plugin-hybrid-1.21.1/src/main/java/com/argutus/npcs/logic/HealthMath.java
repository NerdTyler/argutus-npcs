package com.argutus.npcs.logic;

/**
 * Citizen health math (ArgutusNPCs v1.1) and the GOVERNMENT HEALTH
 * TABLE (Tyler's binding modification): governments differ in health
 * propensity. Each government carries a baseline health its citizens
 * drift toward, a healthcare quality (recovery / plague care), and a
 * plague propensity multiplier on outbreak probability (lower = less
 * likely to sicken).
 *
 * House-style readings: technocracy runs clinics and data (best care,
 * least plague); the warband lives hard and dies young; feudal
 * villages have a leech and a prayer. Oligarchy care is bought, so
 * its baseline is purse-stratified; junta guards are kept fit by the
 * state while civilians get the leftovers.
 *
 * Pure logic, tested.
 */
public final class HealthMath {
    private HealthMath() {}

    /** One row of the government health table. */
    public record GovHealth(double baselineHealth, double healthcareQuality, double plaguePropensity) {}

    private static final GovHealth DEFAULT = new GovHealth(65, 0.5, 1.0);

    /** The table. Government ids are lowercase; unknown ids get the middling default row. */
    public static GovHealth forGovernment(String governmentId) {
        if (governmentId == null) return DEFAULT;
        return switch (governmentId.toLowerCase()) {
            case "technocracy" -> new GovHealth(85, 0.9, 0.6);
            case "collective"   -> new GovHealth(78, 0.8, 0.8);
            case "theocracy"    -> new GovHealth(70, 0.6, 0.9); // faith healing varies; see the tenet hook
            case "fascist"      -> new GovHealth(76, 0.7, 0.85); // state fitness programs; Dread stress lands in drift inputs
            case "republic"     -> new GovHealth(74, 0.7, 1.0);
            case "oligarchy"    -> new GovHealth(58, 0.6, 1.0); // below-threshold row; the rich buy better (effectiveBaseline)
            case "monarchy"     -> new GovHealth(68, 0.55, 1.0);
            case "junta"        -> new GovHealth(66, 0.6, 1.0); // civilian row; guards get +10 (baselineFor)
            case "anarchist"    -> new GovHealth(60, 0.3, 1.2); // no organized care, highly variable
            case "feudal"       -> new GovHealth(55, 0.4, 1.15);
            case "warband"      -> new GovHealth(50, 0.35, 1.25);
            default -> DEFAULT;
        };
    }

    public static double baselineHealth(String governmentId) {
        return forGovernment(governmentId).baselineHealth();
    }

    public static double healthcareQuality(String governmentId) {
        return forGovernment(governmentId).healthcareQuality();
    }

    public static double plaguePropensity(String governmentId) {
        return forGovernment(governmentId).plaguePropensity();
    }

    /** A healing tenet raises theocracy care to 0.85; other governments are unaffected. */
    public static double healthcareQuality(String governmentId, boolean hasHealingTenet) {
        if (hasHealingTenet && governmentId != null && governmentId.equalsIgnoreCase("theocracy")) return 0.85;
        return healthcareQuality(governmentId);
    }

    /**
     * Oligarchy stratification: a purse at or above the rich threshold
     * buys a baseline of 88; below it, 58. Other governments ignore
     * the purse entirely.
     */
    public static double effectiveBaseline(String governmentId, double purse, double richThreshold) {
        if (governmentId != null && governmentId.equalsIgnoreCase("oligarchy")) {
            return purse >= richThreshold ? 88.0 : 58.0;
        }
        return baselineHealth(governmentId);
    }

    /** Junta guards are kept fighting-fit: +10 baseline over the civilian row. */
    public static double baselineFor(String governmentId, boolean isGuard) {
        double base = baselineHealth(governmentId);
        if (isGuard && governmentId != null && governmentId.equalsIgnoreCase("junta")) base += 10.0;
        return clampHealth(base);
    }

    /** Doctrine hook: a scholarly doctrine adds +4 baseline (applied after role adjustments). */
    public static double baselineFor(String governmentId, boolean isGuard, boolean scholarlyDoctrine) {
        double base = baselineFor(governmentId, isGuard);
        if (scholarlyDoctrine) base += 4.0;
        return clampHealth(base);
    }

    /**
     * Health drift over {@code steps} daily steps toward an effective
     * target: the government baseline, lifted by food variety and
     * dragged down by crowding, dangerous work and age. Each step
     * closes 5% of the remaining gap; the score stays within 0..100.
     * All condition inputs are 0..1 (ageFactor: 0 = prime, 1 = frail).
     */
    public static double drift(double current, double baseline, double foodVariety,
                               double crowding, double workDanger, double ageFactor, int steps) {
        double target = baseline
                + (clamp01(foodVariety) - 0.5) * 10.0
                - clamp01(crowding) * 15.0
                - clamp01(workDanger) * 10.0
                - clamp01(ageFactor) * 10.0;
        double score = clampHealth(current);
        for (int i = 0; i < Math.max(0, steps); i++) {
            score = clampHealth(score + (target - score) * 0.05);
        }
        return score;
    }

    /** Sickly citizens work a little slower, the hale a little faster. Small by design. */
    public static double workRateModifier(double health) {
        double m = (clampHealth(health) - 70.0) / 100.0;
        return Math.max(-0.15, Math.min(0.10, m));
    }

    private static double clampHealth(double v) { return Math.max(0, Math.min(100, v)); }
    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
}
