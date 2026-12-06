package com.argutus.npcs.logic;

/**
 * Plague math (ArgutusNPCs v1.1): outbreak seeding, daily spread, and
 * daily outcomes under care. The government's plague propensity and
 * healthcare quality come from the HealthMath table; this class is
 * the epidemic mechanics on top of it. Rolls are passed in so every
 * outcome is deterministic under test. Pure logic, tested.
 */
public final class PlagueMath {
    private PlagueMath() {}

    /** Default care cost charged per sick citizen per day (config may override via the param). */
    public static final double DEFAULT_CARE_COST_PER_SICK_PER_DAY = 2.0;

    /**
     * Probability an outbreak seeds today: the base rate, amplified by
     * arriving vectors (travelers/caravans) and crowding, scaled by
     * the government's plague propensity.
     */
    public static double seedProbability(double baseRate, int vectorArrivals, double crowding, double govPropensity) {
        double p = Math.max(0, baseRate)
                * (1.0 + 0.25 * Math.max(0, vectorArrivals))
                * (0.5 + clamp01(crowding))
                * Math.max(0, govPropensity);
        return Math.min(0.95, p);
    }

    /** Seeding roll: true when the roll falls under the seed probability. */
    public static boolean seedChance(double baseRate, int vectorArrivals, double crowding,
                                     double govPropensity, double roll) {
        return roll < seedProbability(baseRate, vectorArrivals, crowding, govPropensity);
    }

    /**
     * New infections today: the sick expose the susceptible share of
     * the town; crowding spreads it, sanitation strangles it (full
     * sanitation = no spread). Deterministic rounding.
     */
    public static int spreadDaily(int sick, int population, double crowding, double sanitation) {
        if (sick <= 0 || population <= 0) return 0;
        int susceptible = Math.max(0, population - sick);
        if (susceptible == 0) return 0;
        double beta = 0.3 * (0.5 + clamp01(crowding)) * (1.0 - clamp01(sanitation));
        int fresh = (int) Math.round(sick * beta * susceptible / (double) population);
        return Math.max(0, Math.min(susceptible, fresh));
    }

    /** Per-day fractions of the sick who die and who recover under the care actually present. */
    public record Outcome(double mortalityPerDay, double recoveryPerDay) {}

    /**
     * Daily outcome under care. Mortality is worst at quality 0 with
     * nobody tending the sick (0.03/day) and falls to ≈0.001/day at
     * quality 1 with a healer present; priests comfort (small mortality
     * relief, small recovery help), healers do the heavy lifting.
     * Coverages are 0..1.
     */
    public static Outcome dailyOutcome(double healthcareQuality, double healerCoverage, double priestCoverage) {
        double q = clamp01(healthcareQuality);
        double healers = clamp01(healerCoverage);
        double priests = clamp01(priestCoverage);
        double mortality = 0.001 + 0.029 * (1.0 - q) * (1.0 - q)
                * (1.0 - 0.3 * healers) * (1.0 - 0.15 * priests);
        double recovery = 0.02 + 0.25 * q + 0.15 * healers + 0.05 * priests;
        return new Outcome(Math.min(0.03, mortality), Math.min(0.9, recovery));
    }

    /** A quarantined town trades at a trickle and infects at a quarter rate. */
    public static double quarantineSpreadMultiplier() {
        return 0.25;
    }

    /** Total daily care bill for the sick under care, at the given per-head rate. */
    public static double careCostPerDay(int sick, double costPerSickPerDay) {
        return Math.round(Math.max(0, sick) * Math.max(0, costPerSickPerDay) * 100.0) / 100.0;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
}
