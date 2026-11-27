package com.argutus.npcs.logic;

/**
 * Crime math (ArgutusNPCs v1.1): theft, smuggling, black markets and
 * fines. Crime is pressure with an outlet: sly or restless citizens
 * under hardship (unpaid, hungry, dreading) skim a little; tolls
 * pushed to their cap breed smugglers; monopolies and tax spikes
 * breed black markets. Rolls are passed in for determinism.
 * Pure logic, tested.
 */
public final class CrimeMath {
    private CrimeMath() {}

    /** Theft probability: a small base temptation, a real push from a sly/restless trait, scaled by hardship 0..1. */
    public static double theftProbability(boolean slyOrRestless, double hardship) {
        double p = 0.01 + (slyOrRestless ? 0.12 : 0.0) + Math.max(0, Math.min(1, hardship)) * 0.20;
        return Math.min(0.90, p);
    }

    /** Theft roll: true when the roll falls under the theft probability. */
    public static boolean theftChance(boolean slyOrRestless, double hardship, double roll) {
        return roll < theftProbability(slyOrRestless, hardship);
    }

    /** Fraction of a chest skimmed per theft: 2%–5% — a skim, never a heist. */
    public static double theftAmountFraction(double roll) {
        return 0.02 + Math.max(0, Math.min(1, roll)) * 0.03;
    }

    /** Units taken from a chest of {@code units} at the given roll. */
    public static int theftAmount(int units, double roll) {
        if (units <= 0) return 0;
        return (int) Math.round(units * theftAmountFraction(roll));
    }

    /**
     * Chance a theft is caught, from guard coverage of the town:
     * no guards, no catch; coverage saturates at a 90% catch chance.
     */
    public static double catchChance(int guardsInTown, int totalCitizens) {
        if (guardsInTown <= 0 || totalCitizens <= 0) return 0.0;
        double coverage = guardsInTown / (double) totalCitizens;
        return Math.min(0.90, coverage * 2.5);
    }

    /**
     * Smuggling probability from how hard the toll bites: at or below
     * half the fair cap nobody bothers; it climbs steeply as the toll
     * approaches and passes the cap.
     */
    public static double smugglingChance(double tollRate, double tollCap) {
        double ratio;
        if (tollCap <= 0) ratio = tollRate > 0 ? 1.0 : 0.0;
        else ratio = Math.max(0, tollRate) / tollCap;
        return Math.max(0, Math.min(0.85, (ratio - 0.5) * 0.8));
    }

    /** Chance a smuggler is caught, from how well the route is guarded (coverage 0..1). */
    public static double smugglerCatchChance(double routeGuardCoverage) {
        return 0.05 + 0.70 * Math.max(0, Math.min(1, routeGuardCoverage));
    }

    /** A black market appears when a monopoly squeezes supply OR a tax spike squeezes purses. */
    public static boolean blackMarketAppears(boolean monopolyActive, boolean taxSpike) {
        return monopolyActive || taxSpike;
    }

    /** Fine for a theft: the stolen value scaled by the law's multiplier, rounded to cents. */
    public static double fineFor(double theftValue, double multiplier) {
        return Math.round(Math.max(0, theftValue) * Math.max(0, multiplier) * 100.0) / 100.0;
    }
}
