package com.argutus.npcs.logic;

import java.util.Set;

/**
 * ArgutusFaith foundation math (FAITH-SPEC.md, Phase 10 — spec-level
 * system; this pure logic ships tested with the NPCs 1.0.0 tree).
 * Religious composition mirrors the racial composition bands; drift
 * is deliberately SLOW (%/week scale); synergies are named and
 * capped like every house system.
 */
public final class FaithMath {
    private FaithMath() {}

    public enum FaithComposition { HOLY_STATE, DOMINANT, MIXED, FREE_FAITH }

    /** Weekly-snapshot bands, mirroring Factions racial composition. */
    public static FaithComposition composition(double topFaithPercent) {
        if (topFaithPercent >= 90) return FaithComposition.HOLY_STATE;
        if (topFaithPercent >= 75) return FaithComposition.DOMINANT;
        if (topFaithPercent <= 40) return FaithComposition.FREE_FAITH;
        return FaithComposition.MIXED;
    }

    /** Temple/altar synergy multiplier in own land by composition band. */
    public static double synergyMultiplier(FaithComposition band) {
        return switch (band) {
            case HOLY_STATE -> 1.0;
            case DOMINANT -> 0.5;
            case MIXED -> 0.25;
            case FREE_FAITH -> 0.0; // no dominant faith to synergize — friction is low instead
        };
    }

    /**
     * One day of conversion pressure (percentage points toward the
     * temple's faith) for a citizen in range. Temple presence is the
     * base; a priest roughly doubles local conversion; missionaries
     * add a small traveling term; state pressure applies only where
     * the government steers faith (theocracy/fascist subordination).
     * Susceptibility is shared with ideology (misery radicalizes).
     */
    public static double dailyConversion(double templeBasePerDay, boolean priestPresent,
                                         double missionaryTerm, double statePressure,
                                         double susceptibility) {
        double flow = templeBasePerDay * (priestPresent ? 2.0 : 1.0)
                + Math.max(0, missionaryTerm)
                + Math.max(0, statePressure);
        return Math.round(flow * Math.max(0, susceptibility) * 10000.0) / 10000.0;
    }

    /** Pacing guard: default temple drift keeps a full conversion on the %/week scale, never %/day stampedes. */
    public static boolean withinPacing(double dailyPercent) {
        return dailyPercent >= 0 && dailyPercent <= 0.5;
    }

    // ---------- schism ----------

    /**
     * Schism trigger score: a faith schisms when it is LARGE and
     * TENSE — prophet events, an ideological government change over
     * it, and foreign missionary success all feed tension.
     */
    public static double schismScore(int adherents, int sizeThreshold,
                                     double prophetTension, double governmentChangeTension,
                                     double missionaryTension) {
        if (adherents < Math.max(1, sizeThreshold)) return 0;
        double sizeFactor = Math.min(1.5, adherents / (double) Math.max(1, sizeThreshold));
        return Math.round((prophetTension + governmentChangeTension + missionaryTension) * sizeFactor * 100.0) / 100.0;
    }

    public static boolean schismEligible(double schismScore, double threshold) {
        return schismScore >= threshold;
    }

    // ---------- named synergies ----------

    public static final Set<String> SYNERGIES = Set.of(
            "HOLY_HOMELAND",      // already in Factions — cross-reference only
            "CURSED_THEOCRACY",   // already in Factions — cross-reference only
            "MERCHANT_CHURCH", "HARVEST_COMMUNION", "DEATH_SANCTIFIED");

    /** Merchant Church: Oligarchy + Wealth-tenet state faith → temple charter income ×2. */
    public static double charterIncomeMultiplier(String governmentId, Set<String> stateFaithTenets, boolean isStateFaith) {
        if (isStateFaith && governmentId != null && governmentId.equalsIgnoreCase("oligarchy")
                && stateFaithTenets != null && stateFaithTenets.contains("WEALTH")) return 2.0;
        return 1.0;
    }

    /** Harvest Communion: Collective + Harvest-tenet faith → communal food efficiency bonus (fraction). */
    public static double foodEfficiencyBonus(String governmentId, Set<String> faithTenets, boolean adopted) {
        if (adopted && governmentId != null && governmentId.equalsIgnoreCase("collective")
                && faithTenets != null && faithTenets.contains("HARVEST")) return 0.15;
        return 0.0;
    }

    /** Death Sanctified: an undead ethnostate adopting an Undeath faith waives funeral costs. */
    public static boolean deathSanctified(Set<String> stateFaithTenets, boolean undeadEthnostate, boolean isStateFaith) {
        return isStateFaith && undeadEthnostate && stateFaithTenets != null && stateFaithTenets.contains("UNDEATH");
    }

    /**
     * Funeral cost into the death waterfall (§4.6.1): a priest present
     * halves it; Death Sanctified waives it entirely (and the temple
     * share then counts as the estate state share — handled by the
     * waterfall caller).
     */
    public static double funeralCost(double baseFuneral, boolean priestPresent, boolean deathSanctified) {
        if (deathSanctified) return 0;
        return priestPresent ? baseFuneral * 0.5 : baseFuneral;
    }
}
