package com.argutus.npcs.logic;

import java.util.Locale;

/**
 * Market-health guardrails for NPC industry sales (SPEC §56.3,
 * NPCs 1.5.18) — the pure math behind Tyler's hard law: industry
 * sells into DivinityEconomy's market, the market adjusts, and
 * NPC sellers must never be able to flatline an item to zero.
 *
 * Tyler's orders: 2026-11-29 12:40 "The industry makes money by
 * selling to divinity? And adjusting" · 12:41 "Dont let them zero
 * out / Let them contribute in a healthy manner" · 12:43
 * per-government guardrails adopted · <b>12:54 "fun to the max"</b>
 * — the 12:54 ruling LOOSENS the 12:43 table: floors drop and the
 * government spread widens so crashes get dramatic. A loose
 * government can drive an item to 25% of its day-start price in a
 * day (a 75% crash); because the floor re-anchors to each new
 * day-start price, sustained glut compounds downward day after day
 * — a siege, not an execution. The anti-flatline principle
 * survives as the UNIVERSAL FLOOR: no sale may push the modelled
 * price below {@link #UNIVERSAL_FLOOR_PCT}% of the day-start
 * price, for any government, and config cannot lower it.
 *
 * The model is the §50 V2 anchor (§50's PriceMath approach): with
 * day-start price P, day-start quantity Q and elasticity e, the
 * modelled price after s total units sold today is
 * P × (Q / (Q + s))^e. The state (P, Q, e, sold counters) is
 * persisted server-wide per item per day — all factions share one
 * market, so the sold counters are global, with per-faction (or,
 * for anarchist towns, per-town) cap scopes on top.
 *
 * Bukkit-free: prices and quantities are caller-supplied numbers.
 */
public final class MarketPolicyMath {
    private MarketPolicyMath() {}

    /** Tyler's floor under every floor: a sale may never push the modelled price below this % of day-start. NOT configurable away. */
    public static final int UNIVERSAL_FLOOR_PCT = 25;

    /** Default global cross-faction ceiling: all NPC industry combined may sell at most this % of an item's day-start quantity per day. */
    public static final int DEFAULT_GLOBAL_CAP_PCT = 15;

    /**
     * One government's market discipline.
     *
     * @param floorPct   sales stop when the modelled price would fall below this % of the day-start price (before the universal clamp)
     * @param capPct     the seller scope's daily cap, as % of the item's day-start quantity (ignored when dynamicCap)
     * @param dynamicCap technocracy: the cap is computed from the item's elasticity instead of a fixed %
     * @param perTownCap anarchist: the cap binds per TOWN (no faction coordination); everyone else caps per faction
     */
    public record Policy(int floorPct, int capPct, boolean dynamicCap, boolean perTownCap) {}

    /** Unknown governments: a middle-of-the-road discipline (no character either way). */
    public static final Policy FALLBACK = new Policy(50, 5, false, false);

    /**
     * Tyler's policy table as REVISED by the 12:54 ruling
     * (2026-11-29) — the config defaults
     * (director.market-policy.&lt;gov&gt;.floor-pct|cap-pct); the
     * table here is the fallback when config is silent, not a
     * second law. Fascist/collective discipline (70 floor) is
     * unchanged from 12:43 — the contrast is the point.
     *
     * §65 AMENDMENT (1.5.23, named in SPEC §65.4): the fascist
     * and collective CAP moves 2% → 4%. The §65 audit found the
     * 2% cap binds below one day's honest production for a
     * staffed capital industry in a mid-size market (2% of a
     * ~3,000-unit market = 60 units &lt; 154 produced), so the
     * two most disciplined governments could not sell what they
     * made — discipline read as poverty, not prudence. 4% keeps
     * them the tightest sellers in the table (oligarchy is 12),
     * and the anti-crash law is untouched: the 70% floors, the
     * universal 25% floor and the 15% global ceiling all stand.
     */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "fascist" -> new Policy(70, 4, false, false);
            case "collective" -> new Policy(70, 4, false, false);
            case "technocracy" -> new Policy(60, 0, true, false);
            case "junta" -> new Policy(50, 4, false, false);
            case "monarchy" -> new Policy(50, 4, false, false);
            case "theocracy" -> new Policy(50, 4, false, false);
            case "feudal" -> new Policy(40, 5, false, false);
            case "republic" -> new Policy(30, 8, false, false);
            case "warband" -> new Policy(25, 8, false, false);
            case "oligarchy" -> new Policy(25, 12, false, false);
            case "anarchist" -> new Policy(25, 8, false, true);
            default -> FALLBACK;
        };
    }

    /** The floor a government actually trades under: its configured floor, never below the universal 25. */
    public static int effectiveFloorPct(int configuredFloorPct) {
        return Math.max(UNIVERSAL_FLOOR_PCT, configuredFloorPct);
    }

    /** The floor a policy actually trades under (universal clamp applied). */
    public static int effectiveFloorPct(Policy p) {
        return effectiveFloorPct(p.floorPct());
    }

    /** Technocracy's dynamic cap %: round(2 + 6 × elasticity), clamped to 3–8. */
    public static int dynamicCapPct(double elasticity) {
        long raw = Math.round(2 + 6 * Math.max(0, elasticity));
        return (int) Math.max(3, Math.min(8, raw));
    }

    /** The cap % a policy applies to this item (dynamic for technocracy). */
    public static int capPctFor(Policy p, double elasticity) {
        return p.dynamicCap() ? dynamicCapPct(elasticity) : Math.max(0, p.capPct());
    }

    /** A seller scope's daily cap in units: capPct% of the item's day-start quantity (floored). */
    public static int capUnits(Policy p, int dayStartQty, double elasticity) {
        if (dayStartQty <= 0) return 0;
        return (int) Math.floor(dayStartQty * capPctFor(p, elasticity) / 100.0);
    }

    /** The global cross-faction ceiling in units: globalPct% of the item's day-start quantity (floored). */
    public static int globalCapUnits(int dayStartQty, int globalPct) {
        if (dayStartQty <= 0) return 0;
        return (int) Math.floor(dayStartQty * Math.max(0, globalPct) / 100.0);
    }

    /** The absolute floor price: day-start price × effective floor %. */
    public static double floorPrice(double dayStartPrice, int floorPct) {
        return Math.max(0, dayStartPrice) * effectiveFloorPct(floorPct) / 100.0;
    }

    /**
     * The V2-anchored modelled price after {@code soldTotal} units
     * sold today: P × (Q / (Q + s))^e. With no elasticity (or no
     * quantity anchor) the price never moves.
     */
    public static double modelledPrice(double dayStartPrice, int dayStartQty, int soldTotal, double elasticity) {
        if (dayStartPrice <= 0) return 0;
        if (dayStartQty <= 0 || elasticity <= 0 || soldTotal <= 0) return dayStartPrice;
        return dayStartPrice * Math.pow(dayStartQty / (double) (dayStartQty + soldTotal), elasticity);
    }

    /**
     * The most units that may still be sold today before the
     * modelled price would breach the floor — the closed-form
     * inverse of {@link #modelledPrice}: selling x more units
     * keeps the price at or above the floor iff
     * x ≤ Q × (P / floor)^(1/e) − Q − soldSoFar. Unlimited (by the
     * floor) when the price cannot move; 0 when the floor is at or
     * above the day-start price.
     */
    public static int maxSellableForFloor(double dayStartPrice, int dayStartQty, int soldSoFar,
                                          double elasticity, int floorPct) {
        double floor = floorPrice(dayStartPrice, floorPct);
        if (dayStartPrice <= 0 || floor >= dayStartPrice) return 0;
        if (dayStartQty <= 0 || elasticity <= 0) return Integer.MAX_VALUE;
        double x = dayStartQty * Math.pow(dayStartPrice / floor, 1.0 / elasticity) - dayStartQty - Math.max(0, soldSoFar);
        if (x <= 0) return 0;
        return (int) Math.floor(x);
    }

    /**
     * The full sale verdict for one tranche attempt: the most
     * units this seller may sell in this pass — the minimum of
     * stock on hand, the seller scope's remaining daily cap, the
     * global ceiling's remainder, and the floor headroom. The
     * per-pass tranche pacing (≤ 25% of remaining cap) is applied
     * by the caller via IndustryMath.trancheSize.
     */
    public static int allowedQty(Policy p, int stockQty, int dayStartQty, int soldByScope, int soldGlobal,
                                 int globalPct, double dayStartPrice, double elasticity) {
        if (stockQty <= 0) return 0;
        int scopeRemaining = capUnits(p, dayStartQty, elasticity) - Math.max(0, soldByScope);
        int globalRemaining = globalCapUnits(dayStartQty, globalPct) - Math.max(0, soldGlobal);
        int floorRemaining = maxSellableForFloor(dayStartPrice, dayStartQty, soldGlobal, elasticity, p.floorPct());
        int allowed = Math.min(Math.min(scopeRemaining, globalRemaining), floorRemaining);
        return Math.max(0, Math.min(stockQty, allowed));
    }

    /**
     * Warband burst pacing: a warband's industry sells ONLY at the
     * 04:00 full cycle and the 16:00 decisions pass. Every other
     * government sells at any pass.
     */
    public static boolean slotAllowed(String governmentId, int slotHour) {
        if (governmentId != null && governmentId.equalsIgnoreCase("warband"))
            return slotHour == 4 || slotHour == 16;
        return true;
    }
}
