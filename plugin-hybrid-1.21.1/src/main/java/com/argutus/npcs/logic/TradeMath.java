package com.argutus.npcs.logic;

/**
 * Director trade (SPEC §50, NPCs 1.5.15) — the pure math of the
 * priced, deadline-gated amendment to the 2026-11-28 rule "no
 * material spawning (shortfalls = buy contracts)".
 *
 * PRICING (Tyler's ruling 2026-11-29 11:45 EST: "Reprice §50
 * from real market values"): the per-item market reference is
 * DivinityEconomy's current price for the material (or, while
 * the market is down, the price backup's shadow price — see
 * PriceMath; the caller resolves the reference, this class only
 * prices from it). Absent a reference, the flat contract basis
 * of the original design (the Director's 2.0/unit family) is
 * the per-item fallback.
 *
 *   IMPORT unit = max(importMult × market, the contract's own
 *                 unit price) — the floor is deliberate: an
 *                 import must NEVER undercut the contract it
 *                 replaces, or the Director would rationally
 *                 abandon the real contract market.
 *                 No market reference: importMult × contract unit.
 *   EXPORT unit = exportMult × market, else exportMult × flat.
 *
 * BUY SIDE: a Director material buy contract that stays
 * unfilled past the deadline is imported at that unit price —
 * the treasury pays, the money is burned (no counterparty),
 * the goods land in the material chest. The slice taken is
 * bounded by BOTH the spendable treasury (above the reserve
 * floor / inside the remaining daily budget, as the caller
 * computes it) AND the per-action cap.
 *
 * SELL SIDE: a town's material-chest surplus — stock beyond
 * the reserved bills of its queued + active projects plus a
 * buffer — exports at the export unit price, sliced under the
 * faction's remaining daily sell cap.
 *
 * Contract age rides the contract's OWN clock: Companies
 * stamps createdAt in epoch millis and expires contracts on
 * wall-clock hours (72h), so age is measured in whole
 * wall-clock days here — the Director passes merely evaluate
 * the verdict when they run.
 *
 * Bukkit-free: items are names, money is doubles, time is millis.
 */
public final class TradeMath {
    private TradeMath() {}

    public static final long DAY_MILLIS = 86_400_000L;
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ contract age / deadline

    /** Whole days a contract has stood on the board (its own wall clock; never negative). */
    public static long ageDays(long createdAtMillis, long nowMillis) {
        if (createdAtMillis <= 0 || nowMillis <= createdAtMillis) return 0;
        return (nowMillis - createdAtMillis) / DAY_MILLIS;
    }

    /** Units of a contract not yet delivered. */
    public static int remaining(int amount, int delivered) {
        return Math.max(0, amount - Math.max(0, delivered));
    }

    /**
     * The deadline verdict: a remainder is still owed AND the
     * contract has stood unfilled for at least {@code afterDays}
     * whole days. The boundary is inclusive — a contract posted
     * exactly {@code afterDays} ago has seen that many daily cycles.
     */
    public static boolean deadlineHit(long createdAtMillis, long nowMillis, int afterDays,
                                      int amount, int delivered) {
        return remaining(amount, delivered) > 0
                && ageDays(createdAtMillis, nowMillis) >= Math.max(0, afterDays);
    }

    /**
     * §70 GAP-1 (1.5.34): the deadline-import candidacy of one
     * contract. A PARTIALLY delivered contract is a candidate —
     * the import covers the REMAINDER (remaining() already
     * computes the owed slice); the shipped selection's
     * delivered&gt;0 exclusion made partial contracts
     * import-proof forever. ACCEPTED contracts are never
     * candidates: Republic law forbids a poster cancelling an
     * accepted contract.
     */
    public static boolean deadlineImportable(String state, boolean hasAcceptor, long createdAtMillis,
                                             long nowMillis, int afterDays, int amount, int delivered) {
        return "OPEN".equals(state) && !hasAcceptor
                && deadlineHit(createdAtMillis, nowMillis, afterDays, amount, delivered);
    }

    /**
     * §70 GAP-1's other half: an ACCEPTED contract past its
     * deadline with a remainder still owed. It is never cancelled
     * by the import pass — its deadline extends to its own
     * expiry, and the pass logs it in the Director's briefing.
     */
    public static boolean acceptedPastDeadline(String state, boolean hasAcceptor, long createdAtMillis,
                                               long nowMillis, int afterDays, int amount, int delivered) {
        return "ACCEPTED".equals(state) && hasAcceptor
                && deadlineHit(createdAtMillis, nowMillis, afterDays, amount, delivered);
    }

    // ------------------------------------------------------------ pricing

    /**
     * The import unit price for one contract being replaced:
     * the greater of (import multiplier × market reference) and
     * the contract's OWN unit price (the floor). With no market
     * reference at all, the original design: multiplier × the
     * contract's unit price.
     */
    public static double importUnitPrice(double contractUnitPrice, double mult, Double marketUnit) {
        double contract = Math.max(0, contractUnitPrice);
        double m = Math.max(0, mult);
        if (marketUnit == null) return contract * m;
        return Math.max(m * Math.max(0, marketUnit), contract);
    }

    /**
     * The export unit price for one item: export multiplier ×
     * the market reference when the item is priced, else the
     * multiplier × the flat reference basis.
     */
    public static double exportUnitPrice(double flatReference, double mult, Double marketUnit) {
        double basis = marketUnit != null ? Math.max(0, marketUnit) : Math.max(0, flatReference);
        return basis * Math.max(0, mult);
    }

    // ------------------------------------------------------------ imports (buy side)

    /** One import slice: whole units bought, the per-unit import price, and the total burned from the treasury. */
    public record ImportQuote(int qty, double unitPrice, double totalCost) {}

    /**
     * The largest whole-unit import whose total cost fits BOTH
     * the spendable amount and the per-action cap, at the import
     * unit price for the contract being replaced.
     */
    public static ImportQuote importQuote(double contractUnitPrice, double mult, Double marketUnit,
                                            int qtyWanted, double spendable, double actionCap) {
        double unit = importUnitPrice(contractUnitPrice, mult, marketUnit);
        if (qtyWanted <= 0 || unit <= 0) return new ImportQuote(0, unit, 0);
        int bySpend = (int) Math.floor((Math.max(0, spendable) + EPS) / unit);
        int byAction = (int) Math.floor((Math.max(0, actionCap) + EPS) / unit);
        int qty = Math.min(qtyWanted, Math.min(bySpend, byAction));
        return new ImportQuote(qty, unit, qty * unit);
    }

    // ------------------------------------------------------------ surplus sales (sell side)

    /** Buffer units held back above a reserved bill: bufferPct of the reserved qty, rounded UP. */
    public static int bufferQty(int reserved, int bufferPct) {
        if (reserved <= 0 || bufferPct <= 0) return 0;
        return (int) Math.ceil(reserved * (bufferPct / 100.0));
    }

    /**
     * Sellable surplus of one item in one town's material chest:
     * stock beyond the reserved bills of the town's queued + active
     * projects and the buffer over them. Zero-reserved stock is all
     * surplus; stock at or below the reserve never sells.
     */
    public static int surplusQty(int stock, int reserved, int bufferPct) {
        if (stock <= 0) return 0;
        return Math.max(0, stock - Math.max(0, reserved) - bufferQty(Math.max(0, reserved), bufferPct));
    }

    /** Total treasury value of a sale of {@code qty} units at {@code unitPrice}. */
    public static double saleValue(int qty, double unitPrice) {
        return Math.max(0, qty) * Math.max(0, unitPrice);
    }

    /** The largest whole-unit slice of a surplus whose sale value fits the remaining daily sell cap. */
    public static int sellSlice(int qtyWanted, double unitValue, double capRemaining) {
        if (qtyWanted <= 0 || unitValue <= 0) return 0;
        int byCap = (int) Math.floor((Math.max(0, capRemaining) + EPS) / unitValue);
        return Math.min(qtyWanted, byCap);
    }
}
