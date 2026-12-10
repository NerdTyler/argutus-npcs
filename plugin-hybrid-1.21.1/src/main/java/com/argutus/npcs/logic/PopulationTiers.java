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

    /**
     * One record judged for the tier headcount (1.5.52: THE single
     * qualifying definition — the daily beat and recalcTier both call
     * {@link #qualifyingWeight}, so the tier can no longer depend on
     * which path computed it). Kind is deliberately absent: a housed
     * faction worker counts exactly like a housed faction citizen —
     * the pre-1.5.52 recalcTier counted CITIZEN-kind only and read
     * NONE for a town of housed workers, which silently blocked NPC
     * company founding/re-charter on the join/late-connect paths.
     *
     * @param factionOwned owned by the faction being tiered (band and
     *        company records never count toward a faction tier)
     * @param housed bed assigned
     * @param excluded DEAD, QUIT, DISABLED or PRISONER
     * @param zombie zombie existence (flesh beat, no tier credit)
     * @param child child life stage (weighted, no wage to settle)
     * @param elder elder life stage (pensioned resident)
     * @param injured injured adult (sick-pay rule)
     * @param touring away on a tourism trip (not home to be counted)
     * @param settledToday paid+fed today; for an injured citizen,
     *        fed+stipended. Outside the daily run this is the proxy
     *        "unpaidDays == 0" (the last beat settled) — same pool,
     *        same weights, documented approximation.
     */
    public record TierCandidate(boolean factionOwned, boolean housed, boolean excluded,
                                boolean zombie, boolean child, boolean elder,
                                boolean injured, boolean touring, boolean settledToday) {}

    /**
     * Tier weight of one candidate. Branch order mirrors the daily
     * beat: child, elder and injured are judged before touring, so a
     * touring child/elder still counts and an injured citizen counts
     * on a fed+stipended day; a touring adult and an unsettled adult
     * count nothing.
     */
    public static double qualifyingWeight(TierCandidate c, double childWeight) {
        if (!c.factionOwned() || !c.housed() || c.excluded() || c.zombie()) return 0;
        if (c.child()) return Math.max(0, Math.min(1, childWeight));
        if (c.elder()) return 1.0;
        if (c.injured()) return c.settledToday() ? 1.0 : 0;
        if (c.touring()) return 0;
        return c.settledToday() ? 1.0 : 0;
    }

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
