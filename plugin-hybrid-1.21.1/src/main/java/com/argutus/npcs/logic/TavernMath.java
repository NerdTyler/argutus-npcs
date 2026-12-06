package com.argutus.npcs.logic;

/**
 * The tavern bonus (SPEC §66.10, 1.5.24 — Tyler 2026-11-29 15:36 +
 * 15:38 EST: "add taverns to industry as well" / "i meant, taverns
 * get a bonus just like hospitals speed up healing").
 *
 * A tavern is an ACCELERATOR building, parallel to the hospital:
 * the hospital speeds the body's recovery; the tavern speeds the
 * town's social economy. Every channel below moves WHERE and HOW
 * FAST existing purse money circulates — never how much exists.
 * No conjured demand, no new money (§65 reconciliation, §66.11):
 *
 *  - SPENDING: citizens of a tavern town spend a larger share of
 *    their income each day, and the services share of that spend
 *    lands in the tavern operator's till instead of the generic
 *    services channel. Velocity up, retention drag down.
 *  - TOURISM: a tavern is a §63 draw; tourists who reach a tavern
 *    town stay a day longer and spend against a higher daily cap —
 *    still bounded by the purse they actually carry.
 *  - ARRIVALS: the Director's growth chain gets one extra round in
 *    a tavern town — recruits fill faster where the town is alive.
 *    The hire fee is still paid in full for every arrival; the
 *    tavern buys speed, not people.
 */
public final class TavernMath {
    private TavernMath() {}

    /** The §63 destination weight of a standing tavern — level with the market's pull. */
    public static final int DRAW_WEIGHT = 2;

    /** Daily purse-spend fraction in a tavern town: base + bonus, hard-capped below total. */
    public static double spendFraction(double baseFraction, double bonus, boolean tavernOpen) {
        if (!tavernOpen) return baseFraction;
        return Math.min(0.95, Math.max(0.0, baseFraction) + Math.max(0.0, bonus));
    }

    /** Extra stay days a tourist takes in a tavern town (their purse still ends the stay early). */
    public static int stayDays(int rolledDays, int bonusDays, boolean destTavern) {
        return Math.max(1, rolledDays) + (destTavern ? Math.max(0, bonusDays) : 0);
    }

    /** One stay-day's spend cap at the destination: the tavern raises it, the purse still bounds it. */
    public static double spendCap(double baseCap, double mult, boolean destTavern) {
        return destTavern ? baseCap * Math.max(1.0, mult) : baseCap;
    }

    /** Growth-chain rounds available to the Director: the tavern buys one extra round per pass. */
    public static int chainRounds(int baseRounds, boolean tavernOpen) {
        return Math.max(1, baseRounds) + (tavernOpen ? 1 : 0);
    }
}
