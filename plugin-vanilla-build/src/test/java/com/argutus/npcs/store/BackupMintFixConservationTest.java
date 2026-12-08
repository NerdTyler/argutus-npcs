package com.argutus.npcs.store;

import com.argutus.npcs.logic.BackupMarketMath;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §51.11 (1.5.48) — the backup-market money-printer fix's acceptance
 * tests (Tyler's order: "fix the npcs too", mirroring Argutus Market's
 * §M23). Settlement integrates the item's own anchored curve over the
 * shadow travel the trade causes, so the backup CONSERVES money across
 * trade cycles: a round trip over the same shadow interval costs
 * exactly what it pays at 1.0 scales, and the only sinks in a pure
 * player↔backup cycle are a declared spread (sell scale below buy
 * scale), the sub-floor travel a book-draining buy prices and never
 * recovers, and double rounding. Tolerance is declared here once:
 * EPS = 1e-6 absolute — pure double-arithmetic rounding on totals in
 * the thousands; the pre-fix loop profited 4,047.31 per 640-unit
 * cycle on the audited book, six orders of magnitude above it.
 *
 * Every scenario runs through the PRODUCTION settlement helpers
 * (PriceBackupStore.buyTotal / sellTotal — the exact methods
 * BackupMarketCommands settles through) plus the store's own
 * shadowImport / shadowExport, with quantity bounding and §51 cap
 * slicing applied via BackupMarketMath exactly as the command does.
 * There is no test-only re-implementation of settlement.
 *
 * The audited books: the SNAPSHOT book (price 10, qty 100, e=0.5)
 * and the REFERENCE/modded book (basis 1.0, seed qty 100, e=0.5).
 */
class BackupMintFixConservationTest {
    private static final double EPS = 1e-6;
    private static final long DAY = 7;
    private static final double CAP = 400;      // the §51 daily sell cap (config default)
    private static final int MAX_QTY = 640;     // director.backup-market-max-qty (config default)
    private static final String TESTIUM = "TESTIUM";
    private static final String WIDGET = "somemod:widget"; // unlisted modded key → the scrap basis 1.0

    private static PriceBackupStore snapshotBook() {
        PriceBackupStore s = new PriceBackupStore(new File("build/test-tmp"));
        s.recordSnapshot(1, Map.of(TESTIUM, new PriceBackupStore.PricePoint(10.0, 100, 0.5)), 7);
        return s;
    }

    private static PriceBackupStore referenceBook() {
        PriceBackupStore s = new PriceBackupStore(new File("build/test-tmp"));
        s.setReferenceBasis(Map.of(), 1.0);
        return s;
    }

    // ------------------------------------------------------------ command-faithful trade legs

    /** A sell exactly as BackupMarketCommands.sell settles it: flat-quote cap slicing first, then the integrated credit, counter fed the SETTLED credit, shadow exported after. Returns {qty, credit}. */
    private static double[] sell(PriceBackupStore s, UUID p, String key, int want, double sellScale, boolean capped) {
        double unit = BackupMarketMath.playerSellUnit(s.mimicPrice(key), sellScale);
        int qty = Math.min(want, MAX_QTY);
        if (capped) {
            double headroom = BackupMarketMath.sellCreditHeadroom(s.soldToday(p, DAY), CAP);
            qty = BackupMarketMath.sellQtyUnderCap(qty, unit, headroom);
        }
        double credit = s.sellTotal(key, qty, sellScale);
        s.addSoldToday(p, DAY, credit);
        s.shadowExport(key, qty);
        return new double[]{qty, credit};
    }

    /** A buy exactly as BackupMarketCommands.buy settles it: bounded by the shadow stock, integrated cost, shadow imported after. Returns {qty, cost}. */
    private static double[] buy(PriceBackupStore s, String key, int want, double buyScale) {
        int qty = BackupMarketMath.buyQtyBounded(Math.min(want, MAX_QTY), s.shadowQty(key));
        double cost = s.buyTotal(key, qty, buyScale);
        s.shadowImport(key, qty);
        return new double[]{qty, cost};
    }

    // ------------------------------------------------------------ the curve seam

    @Test
    void curveCarriesTheIdenticalAnchorsMimicPriceEvaluates() {
        PriceBackupStore snap = snapshotBook();
        PriceBackupStore.Curve c = snap.curve(TESTIUM);
        assertEquals(10.0, c.anchorPrice(), EPS);
        assertEquals(100.0, c.anchorQty(), EPS);
        assertEquals(0.5, c.elasticity(), EPS);
        assertEquals(100.0, c.shadowQty(), EPS);
        snap.shadowExport(TESTIUM, 640);
        assertEquals(740.0, snap.curve(TESTIUM).shadowQty(), EPS); // the curve reads the CURRENT shadow

        PriceBackupStore ref = referenceBook();
        PriceBackupStore.Curve rc = ref.curve(WIDGET);
        assertEquals(1.0, rc.anchorPrice(), EPS);                  // the scrap basis
        assertEquals(PriceBackupStore.REFERENCE_SEED_QTY, rc.anchorQty(), EPS);
        assertEquals(PriceBackupStore.REFERENCE_ELASTICITY, rc.elasticity(), EPS);
        assertEquals(PriceBackupStore.REFERENCE_SEED_QTY, rc.shadowQty(), EPS);

        // Null exactly when mimicPrice is null.
        assertNull(snap.curve("DIAMOND"));
        assertNull(snap.mimicPrice("DIAMOND"));
        assertNull(new PriceBackupStore(new File("build/test-tmp")).curve(TESTIUM));
    }

    // ------------------------------------------------------------ the audited worked example, post-fix

    @Test
    void auditWorkedExampleIsDead() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        // Pre-fix: sell 640 @ flat 10.00 = 6,400, buy back @ 3.68 = 2,352.69, profit +4,047.31/cycle.
        double[] sale = sell(s, p, TESTIUM, 640, 1.0, false);
        assertEquals(640, sale[0], EPS);
        // Post-fix the sale settles for the curve integral ∫₁₀₀⁷⁴⁰ 100/√q dq = 3440.588204…
        assertEquals(3440.588204, sale[1], 1e-3);
        assertTrue(sale[1] < 6400, "the flat pre-trade payout is gone");
        double[] buyback = buy(s, TESTIUM, 640, 1.0);
        // The buyback walks the same interval back: it costs exactly what the sale paid.
        assertEquals(sale[1], buyback[1], EPS);
        assertEquals(0.0, sale[1] - buyback[1], EPS);
        assertEquals(100.0, s.shadowQty(TESTIUM), EPS);
    }

    // ------------------------------------------------------------ round trips across both books

    @Test
    void sellBuyRoundTripsConserveOnTheSnapshotBook() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        for (int qty : new int[]{1, 7, 40, 64, 100, 400, 640}) {
            double[] sale = sell(s, p, TESTIUM, qty, 1.0, false);
            double[] back = buy(s, TESTIUM, qty, 1.0);
            assertEquals(0.0, sale[1] - back[1], EPS, "snapshot sell→buy " + qty);
            assertEquals(100.0, s.shadowQty(TESTIUM), EPS);
        }
    }

    @Test
    void buySellRoundTripsConserveOnTheSnapshotBook() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        for (int qty : new int[]{1, 7, 40, 99}) { // 100 drains the book to the floor — its own test below
            double[] purchase = buy(s, TESTIUM, qty, 1.0);
            double[] back = sell(s, p, TESTIUM, qty, 1.0, false);
            assertEquals(0.0, back[1] - purchase[1], EPS, "snapshot buy→sell " + qty);
            assertEquals(100.0, s.shadowQty(TESTIUM), EPS);
        }
    }

    @Test
    void roundTripsConserveOnTheReferenceBook() {
        PriceBackupStore s = referenceBook();
        UUID p = UUID.randomUUID();
        for (int qty : new int[]{1, 40, 100, 400, 640}) {
            double[] sale = sell(s, p, WIDGET, qty, 1.0, false);
            double[] back = buy(s, WIDGET, qty, 1.0);
            assertEquals(0.0, sale[1] - back[1], EPS, "reference sell→buy " + qty);
            assertEquals(PriceBackupStore.REFERENCE_SEED_QTY, s.shadowQty(WIDGET), EPS);
        }
        for (int qty : new int[]{1, 40, 99}) {
            double[] purchase = buy(s, WIDGET, qty, 1.0);
            double[] back = sell(s, p, WIDGET, qty, 1.0, false);
            assertEquals(0.0, back[1] - purchase[1], EPS, "reference buy→sell " + qty);
            assertEquals(PriceBackupStore.REFERENCE_SEED_QTY, s.shadowQty(WIDGET), EPS);
        }
    }

    // ------------------------------------------------------------ the capped mint scenarios, post-fix

    @Test
    void cappedSnapshotScenarioNetsZeroPostFix() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        // Pre-fix under the §51 cap: sell slices to 40 → +400 credit, buyback 338.06 → net +61.94/day.
        double[] sale = sell(s, p, TESTIUM, 640, 1.0, true);
        assertEquals(40, sale[0], EPS);                       // the slicing is byte-identical: still 40 units
        assertTrue(sale[1] <= CAP, "the settled credit lands under the cap, was " + sale[1]);
        double[] buyback = buy(s, TESTIUM, (int) sale[0], 1.0);
        assertTrue(sale[1] - buyback[1] <= EPS, "post-fix capped round trip must not profit, net was " + (sale[1] - buyback[1]));
        assertEquals(0.0, sale[1] - buyback[1], EPS);
    }

    @Test
    void cappedModdedScenarioNetsZeroPostFix() {
        PriceBackupStore s = referenceBook();
        UUID p = UUID.randomUUID();
        // Pre-fix (Divinity live, REAL Vault money): sell slices to 400 → +400 real, shadow 500,
        // buyback 178.89 → net +221.11/day. The §51.7 Vault leg rides sellTotal/buyTotal, so
        // the same conservation holds by construction.
        double[] sale = sell(s, p, WIDGET, 640, 1.0, true);
        assertEquals(400, sale[0], EPS);
        assertEquals(500.0, s.shadowQty(WIDGET), EPS);
        assertTrue(sale[1] <= CAP, "the settled credit lands under the cap, was " + sale[1]);
        double[] buyback = buy(s, WIDGET, (int) sale[0], 1.0);
        assertTrue(sale[1] - buyback[1] <= EPS, "post-fix modded round trip must not profit, net was " + (sale[1] - buyback[1]));
        assertEquals(0.0, sale[1] - buyback[1], EPS);
    }

    @Test
    void slicedSaleSettlesUnderTheCapAndTheCounterIsFedTheSettledCredit() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        double[] sale = sell(s, p, TESTIUM, 640, 1.0, true);
        assertEquals(40, sale[0], EPS);
        // The flat estimate for those 40 units was exactly the 400 cap; the settled
        // (integrated) credit is strictly UNDER it — the cap binds as a maximum.
        assertTrue(sale[1] < CAP, "settled credit must land under the flat cap estimate, was " + sale[1]);
        // ...and the sold-today counter carries the SETTLED credit, not the flat estimate.
        assertEquals(sale[1], s.soldToday(p, DAY), EPS);
    }

    // ------------------------------------------------------------ spread + floor

    @Test
    void underASellSpreadTheRoundTripLossIsExactlyTheSpreadOnTheSellLeg() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        double[] sale = sell(s, p, TESTIUM, 640, 0.9, false);   // sell scale 0.9, buy scale 1.0
        double[] buyback = buy(s, TESTIUM, 640, 1.0);
        double loss = buyback[1] - sale[1];
        // sale credit = 0.9 × integral, buyback cost = 1.0 × integral → loss = credit / 9.
        assertEquals(sale[1] / 9.0, loss, 1e-4);
        assertTrue(loss > 0, "the spread is a sink, never a source");
    }

    @Test
    void fullStockBuyThenSellBackNetsNonPositive() {
        PriceBackupStore s = snapshotBook();
        UUID p = UUID.randomUUID();
        // Buying the ENTIRE stock (100 of a 100-shadow book) floors the shadow
        // STATE at 1, but the buy's settlement travel is un-floored: it prices
        // the integral over [0,100] = 2,000 (Market §M23 semantics — a draining
        // buy prices its full quantity). The sell-back runs as the command runs
        // it — at the floored shadow the flat quote is 100/unit, so the §51
        // daily cap slices the sale to 4 units — and its settled credit (the
        // integral over [1,5] ≈ 247.21) never approaches the buy's cost.
        double[] purchase = buy(s, TESTIUM, 100, 1.0);
        assertEquals(100, purchase[0], EPS);
        assertEquals(1.0, s.shadowQty(TESTIUM), EPS);           // SHADOW_FLOOR
        assertEquals(2000.0, purchase[1], EPS);
        double[] back = sell(s, p, TESTIUM, 100, 1.0, true);
        assertEquals(4, back[0], EPS);
        assertTrue(back[1] - purchase[1] <= 0, "a full-stock round trip must not profit, net was " + (back[1] - purchase[1]));
    }

    @Test
    void fullDrainRoundTripLosesTheSubFloorTravel() {
        PriceBackupStore s = snapshotBook();
        // The complete drain, settled end to end: the buy pays the integral
        // over [0,100] = 2,000 (un-floored settlement travel). The sell-back
        // runs through sellTotal directly — the §51 daily cap is a pacing
        // limit on the door, not part of settlement math, and across days a
        // full sell-back completes — starting from the floored shadow state
        // (1) and settling the integral over [1,101] ≈ 1,809.98. The round
        // trip LOSES ≈190.02: the sub-floor travel the buy priced is never
        // paid back (Market §M23's drain result on the same curve). With the
        // floored settlement travel the buy cost 1,800 and this sell-back
        // minted +9.98 — that leak is what the un-floored travel closes.
        double[] purchase = buy(s, TESTIUM, 100, 1.0);
        assertEquals(2000.0, purchase[1], EPS);
        assertEquals(1.0, s.shadowQty(TESTIUM), EPS);
        double back = s.sellTotal(TESTIUM, 100, 1.0);
        assertEquals(1809.98, back, 1e-2);
        assertEquals(-190.02, back - purchase[1], 1e-2);
        assertTrue(back - purchase[1] <= 0, "a full drain round trip must not profit, net was " + (back - purchase[1]));
    }
}
