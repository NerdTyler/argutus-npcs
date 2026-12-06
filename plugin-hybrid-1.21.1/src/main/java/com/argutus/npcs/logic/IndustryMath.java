package com.argutus.npcs.logic;

/**
 * Industry engine arithmetic (SPEC §56, NPCs 1.5.18) — the pure
 * math behind production, sale tranche pacing, and the
 * revenue/dividend protocol.
 *
 * Tyler's orders (2026-11-29): 12:38 "Develop an industry thing /
 * Tie it in with companies too" · 12:40 "The industry makes money
 * by selling to divinity? And adjusting" · 12:41 "Dont let them
 * zero out / Let them contribute in a healthy manner".
 *
 * ACCOUNTING INVARIANT (§56.1): every unit an industry produces
 * is accounted exactly once — it is consumed by the town (fed
 * into the town's chests, from where the EXISTING build/food
 * flows consume it), sold by the §56 sales beat (contract /
 * Divinity / shadow export, with the income in the revenue
 * ledger), or still in the stock ledger. The persisted stock
 * entry carries the cumulative counters (produced / fed / sold /
 * on-hand) and the invariant onHand + fed + sold == produced is
 * testable at any moment.
 *
 * Bukkit-free: counts are ints, money is doubles.
 */
public final class IndustryMath {
    private IndustryMath() {}

    // ------------------------------------------------------------ production

    /**
     * One day's production for one town industry:
     * floor(workers × per-worker × multiplier). The multiplier is
     * the union state read (LaborUnionMath.productionMultiplier:
     * 0 on strike, 1.1 contented, else 1).
     */
    public static int productionUnits(int workers, int perWorker, double multiplier) {
        if (workers <= 0 || perWorker <= 0 || multiplier <= 0) return 0;
        return (int) Math.floor(workers * (double) perWorker * multiplier);
    }

    // ------------------------------------------------------------ §80 site gate

    /**
     * §80 (1.5.39): the industry-site output factor for a company. A
     * company whose industry site STANDS produces at the with-site
     * percentage of its computed yield; without one, at the without-site
     * percentage. Percentages arrive as whole numbers (100 / 50 by
     * default) and are clamped to 0..200 - the gate scales the yield
     * the existing math produced; it never re-derives it.
     */
    public static double siteFactor(boolean siteStands, int withSitePct, int withoutSitePct) {
        int pct = siteStands ? withSitePct : withoutSitePct;
        pct = Math.max(0, Math.min(200, pct));
        return pct / 100.0;
    }

    /** Apply a §80 site factor to a computed yield amount (floor, never negative). */
    public static int gatedYield(int amount, double factor) {
        if (amount <= 0 || factor <= 0) return 0;
        return (int) Math.floor(amount * factor);
    }

    // ------------------------------------------------------------ tranche pacing

    /** The per-pass tranche ceiling: at most this fraction of the seller's REMAINING daily cap may move in one pass. */
    public static final double TRANCHE_FRACTION = 0.25;

    /**
     * This pass's tranche: at most 25% of the seller's remaining
     * daily cap (at least 1 unit while any cap remains — a cap of
     * 3 must still be reachable across the day's passes), never
     * more than the remaining cap, never more than the stock.
     */
    public static int trancheSize(int stockQty, int remainingCapUnits) {
        if (stockQty <= 0 || remainingCapUnits <= 0) return 0;
        int pacing = Math.max(1, (int) Math.floor(remainingCapUnits * TRANCHE_FRACTION));
        return Math.min(stockQty, Math.min(remainingCapUnits, pacing));
    }

    // ------------------------------------------------------------ revenue & dividends

    /** One asset-day's net: contract income + Divinity income (incl. shadow fallback) − wages actually paid. */
    public static double revenueNet(double contractIncome, double divinityIncome, double wagesPaid) {
        return contractIncome + divinityIncome - wagesPaid;
    }

    /**
     * The gross dividend pool due at settlement: yesterday's
     * unpaid arrears plus today's positive net. A negative day
     * adds nothing — losses are the treasury's, never a debt the
     * investors owe back.
     */
    public static double poolDue(double arrearsIn, double net) {
        return Math.max(0, arrearsIn) + Math.max(0, net);
    }

    /**
     * Arrears carried out of a settlement: what the §52 share
     * machinery said should be paid (attempted) minus what the
     * treasury actually covered above its reserve floor (paid).
     * Amounts the ROI caps held back are NOT arrears — like §52
     * rent, they stay with the treasury by design.
     */
    public static double dividendArrears(double attempted, double paid) {
        return Math.max(0, attempted - Math.max(0, paid));
    }
}
