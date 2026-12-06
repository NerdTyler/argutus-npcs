package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §50/§51 price backup store: snapshot round-trip through the
 * map encoding, rolling retention, the shadow's resync, and the
 * §51 ledger's outage lifecycle (open → trade → settle → close,
 * settle twice pays once).
 */
class PriceBackupStoreTest {
    private static final double EPS = 1e-9;

    private static PriceBackupStore store() {
        return new PriceBackupStore(new File("build/test-tmp"));
    }

    private static Map<String, PriceBackupStore.PricePoint> oakTable() {
        return Map.of(
                "OAK_LOG", new PriceBackupStore.PricePoint(0.74, 1000, 0.5),
                "COBBLESTONE", new PriceBackupStore.PricePoint(0.47, 5000, 0.3));
    }

    @Test
    void snapshotRoundTripsThroughTheMapEncoding() {
        PriceBackupStore a = store();
        a.recordSnapshot(12, oakTable(), 7);
        a.shadowImport("OAK_LOG", 250);
        PriceBackupStore b = store();
        b.fromMap(a.toMap());
        assertEquals(12, b.latest().day());
        assertEquals(0.74, b.latest().entries().get("OAK_LOG").price(), EPS);
        assertEquals(5000, b.latest().entries().get("COBBLESTONE").quantity(), EPS);
        assertEquals(750, b.shadowQty("OAK_LOG"), EPS); // the shadow movement survived the round-trip
    }

    @Test
    void emptyMapLoadsAsTheEmptyBook() {
        PriceBackupStore b = store();
        b.fromMap(Map.of());
        assertNull(b.latest());
        assertNull(b.mimicPrice("OAK_LOG"));
        assertFalse(b.outageActive());
        assertEquals(0, b.ledgerBalance(UUID.randomUUID()), EPS);
    }

    @Test
    void retentionKeepsOnlyTheNewestDays() {
        PriceBackupStore a = store();
        for (long d = 1; d <= 10; d++) a.recordSnapshot(d, oakTable(), 7);
        assertEquals(7, a.snapshots().size());
        assertEquals(4, a.snapshots().get(0).day());
        assertEquals(10, a.latest().day());
    }

    @Test
    void aFreshSnapshotReseedsTheShadowToTheAnchor() {
        PriceBackupStore a = store();
        a.recordSnapshot(1, oakTable(), 7);
        a.shadowImport("OAK_LOG", 400);
        assertEquals(600, a.shadowQty("OAK_LOG"), EPS);
        // Resync: the next snapshot's quantities replace the moved shadow wholesale.
        a.recordSnapshot(2, Map.of("OAK_LOG", new PriceBackupStore.PricePoint(0.80, 1200, 0.5)), 7);
        assertEquals(1200, a.shadowQty("OAK_LOG"), EPS);
        assertEquals(0.80, a.mimicPrice("OAK_LOG"), EPS);
    }

    @Test
    void shadowMovesPricesInBothDirections() {
        PriceBackupStore a = store();
        a.recordSnapshot(1, oakTable(), 7);
        assertEquals(0.74, a.mimicPrice("OAK_LOG"), EPS); // anchor
        a.shadowImport("OAK_LOG", 250);
        assertEquals(0.854478, a.mimicPrice("OAK_LOG"), 1e-5); // scarcity: up
        a.shadowExport("OAK_LOG", 500);
        assertEquals(0.661876, a.mimicPrice("OAK_LOG"), 1e-5); // glut: down (shadow back to 1250)
        assertNull(a.mimicPrice("DIAMOND")); // unknown items stay unknown
        assertFalse(a.hasEntry("DIAMOND"));
        assertTrue(a.hasEntry("COBBLESTONE"));
    }

    @Test
    void ledgerLifecycleSettlesExactlyOnce() {
        PriceBackupStore a = store();
        UUID p = UUID.randomUUID();
        long period = a.beginOutageIfNeeded(3);
        assertEquals(1, period);
        assertEquals(period, a.beginOutageIfNeeded(3)); // same outage: no new period
        assertEquals(0, a.ledgerBalance(p), EPS);       // players start at 0
        a.ledgerCredit(p, 120);
        assertFalse(a.ledgerDebit(p, 200));             // never negative
        assertEquals(120, a.ledgerBalance(p), EPS);
        assertTrue(a.ledgerDebit(p, 20));
        assertEquals(100, a.ledgerBalance(p), EPS);
        // Settlement: due once, then the flag closes it.
        assertEquals(100, a.unsettledBalances().get(p), EPS);
        a.markSettled(p);
        assertTrue(a.unsettledBalances().isEmpty());
        assertEquals(0, a.ledgerBalance(p), EPS);
        a.endOutageIfSettled();
        assertFalse(a.outageActive());
        assertEquals(2, a.beginOutageIfNeeded(4));      // the NEXT outage is a new period
    }

    @Test
    void dailySellCreditResetsWithTheDay() {
        PriceBackupStore a = store();
        UUID p = UUID.randomUUID();
        a.addSoldToday(p, 5, 300);
        assertEquals(300, a.soldToday(p, 5), EPS);
        assertEquals(0, a.soldToday(p, 6), EPS);
        a.addSoldToday(p, 6, 10);
        assertEquals(10, a.soldToday(p, 6), EPS);
    }

    @Test
    void tradeLogIsBounded() {
        PriceBackupStore a = store();
        for (int i = 0; i < PriceBackupStore.TRADE_LOG_KEEP + 25; i++) {
            a.logTrade(new PriceBackupStore.TradeLogEntry(1, "P", "id", "OAK_LOG", 1, 0.74, 0.74, i));
        }
        assertEquals(PriceBackupStore.TRADE_LOG_KEEP, a.tradeLog().size());
        assertEquals(25, a.tradeLog().get(0).balanceAfter(), EPS); // the oldest kept is #25
    }

    // ------------------------------------------------------------ §51.7 (1.5.38): the reference book

    @Test
    void futureNamespaceResolvesAndPricesEndToEnd() {
        // A namespace that does not exist anywhere in this codebase or config —
        // the namespace-agnostic guarantee: it resolves and prices with no
        // code or config change, starting at the scrap default.
        PriceBackupStore a = store();
        a.setReferenceBasis(Map.of(), 1.0);
        String key = com.argutus.npcs.logic.ItemKeys.keyOf("SomeFutureMod:Widget");
        assertEquals("somefuturemod:widget", key);
        assertTrue(a.hasEntry(key));
        assertEquals(1.0, a.referenceBasis(key), EPS);                    // unlisted -> the scrap default
        assertEquals(1.0, a.mimicPrice(key), EPS);                        // at the seed, the quote IS the basis
        assertEquals(PriceBackupStore.REFERENCE_SEED_QTY, a.shadowQty(key), EPS);
        a.shadowExport(key, 100);                                          // a glut of sales halves the shadow ratio's root
        assertTrue(a.mimicPrice(key) < 1.0);
        assertEquals(200, a.shadowQty(key), EPS);
        a.shadowImport(key, 150);                                          // buys draw it down: scarcity raises the quote back
        assertEquals(50, a.shadowQty(key), EPS);
        assertTrue(a.mimicPrice(key) > 1.0);
        // ...and the whole book survives the persistence round-trip.
        PriceBackupStore b = store();
        b.fromMap(a.toMap());
        assertEquals(a.mimicPrice(key), b.mimicPrice(key), EPS);
        assertEquals(50, b.shadowQty(key), EPS);
    }

    @Test
    void listedReferencePriceBeatsTheScrapDefault() {
        PriceBackupStore a = store();
        a.setReferenceBasis(Map.of("somefuturemod:widget", 42.0), 1.0);
        assertEquals(42.0, a.referenceBasis("somefuturemod:widget"), EPS);
        assertEquals(42.0, a.mimicPrice("somefuturemod:widget"), EPS);
        assertEquals(1.0, a.referenceBasis("othermod:unlisted"), EPS);     // any other namespace still lands on scrap
        assertTrue(a.tradeableKeys().contains("somefuturemod:widget"));
    }

    @Test
    void referenceBookIgnoresVanillaKeys() {
        PriceBackupStore a = store();
        a.setReferenceBasis(Map.of("minecraft:stone", 99.0, "STONE", 99.0), 1.0);
        assertNull(a.referenceBasis("STONE"));                             // vanilla is Divinity's business, never this book's
        assertNull(a.referencePrice("OAK_LOG"));
        assertNull(a.mimicPrice("OAK_LOG"));                               // no snapshot -> no vanilla quote, as before
        assertFalse(a.hasEntry("OAK_LOG"));
    }

    @Test
    void snapshotItemsAreUntouchedByTheReferenceBook() {
        PriceBackupStore a = store();
        a.recordSnapshot(3, oakTable(), 7);
        a.setReferenceBasis(Map.of("somefuturemod:widget", 42.0), 1.0);
        assertEquals(0.74, a.mimicPrice("OAK_LOG"), EPS);                  // the snapshot anchor, exact as before
        assertTrue(a.tradeableKeys().contains("OAK_LOG"));
        assertTrue(a.tradeableKeys().contains("somefuturemod:widget"));
        assertEquals(42.0, a.mimicPrice("somefuturemod:widget"), EPS);
    }
}
