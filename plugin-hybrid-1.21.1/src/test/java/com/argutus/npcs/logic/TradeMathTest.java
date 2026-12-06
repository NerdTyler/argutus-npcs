package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §50 Director trade: deadline verdicts on the contract's own
 * wall clock, market-priced imports under Tyler's floor rule
 * (2026-11-29 11:45 EST), slicing under caps and the reserve
 * floor, and surplus math at the buffer edges.
 */
class TradeMathTest {
    private static final long DAY = TradeMath.DAY_MILLIS;
    private static final double EPS = 1e-9;

    // ---------------------------------------------------------- deadline

    @Test
    void ageCountsWholeDaysOnTheContractsOwnClock() {
        long t0 = 1_700_000_000_000L;
        assertEquals(0, TradeMath.ageDays(t0, t0));
        assertEquals(0, TradeMath.ageDays(t0, t0 + DAY - 1));
        assertEquals(1, TradeMath.ageDays(t0, t0 + DAY));
        assertEquals(2, TradeMath.ageDays(t0, t0 + 2 * DAY + 3_600_000L));
        assertEquals(0, TradeMath.ageDays(t0, t0 - 5_000L)); // clock skew never negative
        assertEquals(0, TradeMath.ageDays(0, t0));           // unstamped never ages
    }

    @Test
    void deadlineBoundaryIsInclusiveDayByDay() {
        long t0 = 1_700_000_000_000L;
        assertFalse(TradeMath.deadlineHit(t0, t0 + DAY, 2, 64, 0));       // day 1 of 2
        assertTrue(TradeMath.deadlineHit(t0, t0 + 2 * DAY, 2, 64, 0));    // day 2: hit
        assertTrue(TradeMath.deadlineHit(t0, t0 + 3 * DAY, 2, 64, 0));
        assertTrue(TradeMath.deadlineHit(t0, t0, 0, 64, 0));              // zero-day deadline: immediate
    }

    @Test
    void deadlineNeedsARemainder() {
        long t0 = 1_700_000_000_000L;
        assertFalse(TradeMath.deadlineHit(t0, t0 + 9 * DAY, 2, 64, 64));  // fully delivered
        assertFalse(TradeMath.deadlineHit(t0, t0 + 9 * DAY, 2, 64, 80));  // over-delivered clamps
        assertTrue(TradeMath.deadlineHit(t0, t0 + 9 * DAY, 2, 64, 63));   // one unit still owed
        assertEquals(1, TradeMath.remaining(64, 63));
        assertEquals(0, TradeMath.remaining(64, 64));
    }

    // ---------------------------------------------------------- import pricing — the floor rule

    @Test
    void importFloorBindsAtTodaysOakPrices() {
        // Tyler's worked example: market OAK_LOG 0.74 → 1.5 × 0.74 = 1.11,
        // BELOW the 2.0 contract unit — the floor binds at the contract price.
        assertEquals(2.0, TradeMath.importUnitPrice(2.0, 1.5, 0.74), EPS);
    }

    @Test
    void importFloorDoesNotBindWhenTheMarketRunsHot() {
        // Market 3.0 → 1.5 × 3.0 = 4.5 > 2.0 contract unit: the market price rules.
        assertEquals(4.5, TradeMath.importUnitPrice(2.0, 1.5, 3.0), EPS);
    }

    @Test
    void importWithoutAMarketFallsBackToMultiplierTimesContract() {
        assertEquals(3.0, TradeMath.importUnitPrice(2.0, 1.5, null), EPS);
        assertEquals(4.6, TradeMath.importUnitPrice(2.3, 2.0, null), EPS);
    }

    @Test
    void exportPricesOffTheMarketElseTheFlatReference() {
        assertEquals(0.37, TradeMath.exportUnitPrice(2.0, 0.5, 0.74), EPS);  // oak off market
        assertEquals(1.0, TradeMath.exportUnitPrice(2.0, 0.5, null), EPS);   // unpriced: flat 2.0 halved
        assertEquals(0.235, TradeMath.exportUnitPrice(2.0, 0.5, 0.47), EPS); // cobblestone off market
    }

    @Test
    void perItemIndependence() {
        // One item priced, the next not: each resolves on its own basis.
        assertEquals(2.0, TradeMath.importUnitPrice(2.0, 1.5, 0.74), EPS);
        assertEquals(3.0, TradeMath.importUnitPrice(2.0, 1.5, null), EPS);
        assertEquals(0.37, TradeMath.exportUnitPrice(2.0, 0.5, 0.74), EPS);
        assertEquals(1.0, TradeMath.exportUnitPrice(2.0, 0.5, null), EPS);
    }

    // ---------------------------------------------------------- import slicing under caps

    @Test
    void importSlicesUnderTheActionCap() {
        // Floor price 2.0/unit, action cap 200 → at most 100 units even with a rich treasury.
        TradeMath.ImportQuote q = TradeMath.importQuote(2.0, 1.5, 0.74, 500, 10_000, 200);
        assertEquals(100, q.qty());
        assertEquals(200.0, q.totalCost(), EPS);
        assertEquals(2.0, q.unitPrice(), EPS);
    }

    @Test
    void importSlicesUnderSpendableAboveTheFloor() {
        // No market: unit = 1.5 × 2.0 = 3.0 → spendable 90 buys exactly 30.
        TradeMath.ImportQuote q = TradeMath.importQuote(2.0, 1.5, null, 64, 90, 200);
        assertEquals(30, q.qty());
        assertEquals(90.0, q.totalCost(), EPS);
    }

    @Test
    void importTakesTheWholeRemainderWhenEverythingFits() {
        TradeMath.ImportQuote q = TradeMath.importQuote(2.0, 1.5, 0.74, 64, 400, 200);
        assertEquals(64, q.qty());
        assertEquals(128.0, q.totalCost(), EPS);
    }

    @Test
    void importRefusesWhenNothingIsAffordable() {
        assertEquals(0, TradeMath.importQuote(2.0, 1.5, 0.74, 64, 1.0, 200).qty()); // spendable < 1 unit
        assertEquals(0, TradeMath.importQuote(2.0, 1.5, 0.74, 64, 400, 0).qty());   // action cap spent
        assertEquals(0, TradeMath.importQuote(2.0, 1.5, 0.74, 0, 400, 200).qty());  // nothing wanted
        assertEquals(0, TradeMath.importQuote(0, 1.5, null, 64, 400, 200).qty());   // free contract: no price
    }

    // ---------------------------------------------------------- surplus

    @Test
    void bufferRoundsUp() {
        assertEquals(16, TradeMath.bufferQty(64, 25));
        assertEquals(1, TradeMath.bufferQty(1, 25));
        assertEquals(1, TradeMath.bufferQty(3, 25));   // 0.75 → 1
        assertEquals(0, TradeMath.bufferQty(64, 0));
        assertEquals(0, TradeMath.bufferQty(0, 25));
    }

    @Test
    void surplusIsStockBeyondReservePlusBuffer() {
        assertEquals(20, TradeMath.surplusQty(100, 64, 25));  // 100 − 64 − 16
        assertEquals(0, TradeMath.surplusQty(80, 64, 25));    // exactly reserve + buffer
        assertEquals(0, TradeMath.surplusQty(64, 64, 25));    // all reserved
        assertEquals(0, TradeMath.surplusQty(10, 64, 25));    // below reserve: nothing sells
        assertEquals(0, TradeMath.surplusQty(0, 0, 25));
    }

    @Test
    void zeroReservedStockIsAllSurplus() {
        assertEquals(120, TradeMath.surplusQty(120, 0, 25));
        assertEquals(1, TradeMath.surplusQty(1, 0, 25));
    }

    @Test
    void sellSliceRespectsTheDailySellCap() {
        assertEquals(120, TradeMath.sellSlice(120, 0.5, 90));  // value 60 ≤ 90: all of it
        assertEquals(180, TradeMath.sellSlice(500, 0.5, 90));  // 90 / 0.5 = 180 units
        assertEquals(0, TradeMath.sellSlice(120, 0.5, 0));     // cap spent
        assertEquals(0, TradeMath.sellSlice(0, 0.5, 90));
        assertEquals(45.0, TradeMath.saleValue(90, 0.5), EPS);
    }
}
