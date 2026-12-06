package com.argutus.npcs.logic;

/**
 * Population tiers (SPEC §16.3): what makes citizens WANTED.
 * Only citizens who are simultaneously housed (bed assigned), fed and
 * paid count toward the headcount — an idle, unpaid crowd is a drain,
 * not a town. Thresholds are config in production use.
 */
public final class PopulationTiers {
    private PopulationTiers() {}

    public enum Tier { NONE, HAMLET, TOWN, CITY }

    public static Tier tierFor(int qualifyingCitizens, int hamletAt, int townAt, int cityAt) {
        if (qualifyingCitizens >= cityAt) return Tier.CITY;
        if (qualifyingCitizens >= townAt) return Tier.TOWN;
        if (qualifyingCitizens >= hamletAt) return Tier.HAMLET;
        return Tier.NONE;
    }

    /** Extra faction claim allowance granted by the tier (citizens need land to live on). */
    public static int claimBonus(Tier tier) {
        return switch (tier) { case NONE -> 0; case HAMLET -> 2; case TOWN -> 5; case CITY -> 10; };
    }

    /**
     * Player Skill-XP bonus percent for work done in a populated claim.
     * Additive with everything else and small — it lives far under the
     * Factions global +50% XP cap and never touches Jobs money.
     */
    public static int xpBonusPercent(Tier tier) {
        return switch (tier) { case NONE, HAMLET -> 0; case TOWN -> 5; case CITY -> 10; };
    }

    /** Service-desk slots unlocked (Banker → Broker → Shopkeeper → second desk). */
    public static int serviceDeskSlots(Tier tier) {
        return switch (tier) { case NONE -> 0; case HAMLET -> 1; case TOWN -> 3; case CITY -> 4; };
    }

    /** Max citizen flavor contracts the population posts per day. */
    public static int flavorContractsPerDay(Tier tier) {
        return switch (tier) { case NONE -> 0; case HAMLET -> 1; case TOWN -> 3; case CITY -> 5; };
    }

    /** NPC companies (§18) may only be founded in a Town or better. */
    public static boolean npcCompanyEligible(Tier tier) {
        return tier == Tier.TOWN || tier == Tier.CITY;
    }

    /**
     * Daily net estimate for a population, the break-even helper behind
     * the SPEC worked example:
     *   returns = employed × laborFee
     *           + citizens × avgDailySpend × factionCaptureFraction
     *           + citizens × avgDailyTax
     *   costs   = citizens × (stipend + adminFee)
     * Positive = the town pays for itself; negative = drain.
     */
    public static double estimateDailyNet(int citizens, int employedCitizens, double stipendPerCitizen,
                                          double adminFeePerCitizen, double laborFeePerEmployed,
                                          double avgDailySpendPerCitizen, double factionCaptureFraction,
                                          double avgDailyTaxPerCitizen) {
        double returns = employedCitizens * laborFeePerEmployed
                + citizens * avgDailySpendPerCitizen * factionCaptureFraction
                + citizens * avgDailyTaxPerCitizen;
        double costs = citizens * (stipendPerCitizen + adminFeePerCitizen);
        return Math.round((returns - costs) * 100.0) / 100.0;
    }
}
