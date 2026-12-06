package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §56/§57 books: the stock accounting invariant (every produced
 * unit is on hand, fed, or sold — exactly once), per-day revenue
 * entries + the profitable-days count behind technocracy council
 * premiums, union local state, the server-wide market day anchor
 * (counters reset daily, sales register in every scope), annex /
 * dissolution remaps, and the §51 shadow-market fallback path the
 * §56 sales beat takes while DivinityEconomy is down.
 */
class IndustryDataTest {
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ stock invariant

    @Test
    void stockAccountsEveryProducedUnitExactlyOnce() {
        List<Map<String, Object>> stock = new ArrayList<>();
        var e = IndustryData.stockEntry(stock, "", "fac-1", "miner", true);
        IndustryData.setStockItem(e, "COBBLESTONE");
        assertTrue(IndustryData.stockConserves(e));
        IndustryData.produce(e, 100);
        assertEquals(100, IndustryData.stockQty(e));
        assertTrue(IndustryData.stockConserves(e));
        IndustryData.feed(e, 30);   // into the town's material chest
        IndustryData.sell(e, 25);   // out through the §56 sales beat
        assertEquals(45, IndustryData.stockQty(e));
        assertTrue(IndustryData.stockConserves(e)); // 45 + 30 + 25 == 100
        // Overselling / overfeeding clamp at what's on hand — the ledger never goes negative.
        IndustryData.sell(e, 999);
        assertEquals(0, IndustryData.stockQty(e));
        assertTrue(IndustryData.stockConserves(e));
        // Entries are keyed per town + faction + industry; the capital key is "" + faction.
        assertNull(IndustryData.stockEntry(stock, "", "fac-1", "farmer", false));
        assertNull(IndustryData.stockEntry(stock, "town-9", "fac-1", "miner", false));
        assertEquals(1, IndustryData.stockOfTown(stock, "", "fac-1").size());
    }

    // ------------------------------------------------------------ revenue

    @Test
    void revenueEntriesArePerDayAndCountProfitableDays() {
        List<Map<String, Object>> revenue = new ArrayList<>();
        var d1 = IndustryData.revenueEntry(revenue, "", "fac-1", "miner", 10, true);
        IndustryData.revenueAdd(d1, "divinity", 120);
        IndustryData.revenueAdd(d1, "wages", 70);
        var d2 = IndustryData.revenueEntry(revenue, "", "fac-1", "miner", 11, true);
        IndustryData.revenueAdd(d2, "divinity", 10);
        IndustryData.revenueAdd(d2, "wages", 60);
        // Same day + industry resolves to the same entry; a new day is a new entry.
        assertTrue(d1 == IndustryData.revenueEntry(revenue, "", "fac-1", "miner", 10, false));
        assertEquals(2, revenue.size());
        assertEquals(1, IndustryData.profitableDays(revenue, "", "fac-1", "miner", 10, 11));
        assertEquals(0, IndustryData.profitableDays(revenue, "", "fac-1", "miner", 11, 11));
        // Arrears + settlement flags round-trip.
        IndustryData.setRevenueArrears(d1, 33.5);
        assertEquals(33.5, IndustryData.revenueArrears(d1), EPS);
        assertFalse(IndustryData.revenueSettled(d1));
        IndustryData.setRevenueSettled(d1);
        assertTrue(IndustryData.revenueSettled(d1));
    }

    // ------------------------------------------------------------ union locals

    @Test
    void localsCarryMembersFundAndArrears() {
        List<Map<String, Object>> locals = new ArrayList<>();
        var l = IndustryData.local(locals, "town-1", "fac-1", "farmer", true);
        assertEquals("ACTIVE", IndustryData.localState(l));
        IndustryData.setMembers(l, List.of("npc-a", "npc-b"));
        assertEquals(List.of("npc-a", "npc-b"), IndustryData.members(l));
        IndustryData.addFund(l, 12.5);
        IndustryData.addFund(l, -99); // the fund never goes negative through the helper
        assertEquals(0.0, IndustryData.fund(l), EPS);
        IndustryData.addArrears(l, 40);
        IndustryData.addArrears(l, 2.5);
        assertEquals(42.5, IndustryData.arrearsAmount(l), EPS);
        IndustryData.clearArrears(l);
        assertEquals(0.0, IndustryData.arrearsAmount(l), EPS);
        assertEquals(0, IndustryData.arrearsDays(l));
        assertNull(IndustryData.local(locals, "town-1", "fac-1", "miner", false));
    }

    // ------------------------------------------------------------ market day state

    @Test
    void marketDayAnchorsResetCountersAndSalesRegisterInEveryScope() {
        List<Map<String, Object>> market = new ArrayList<>();
        var ms = IndustryData.marketState(market, "OAK_LOG", true);
        IndustryData.anchorMarketDay(ms, 5, 0.74, 1000, 0.5);
        IndustryData.marketRegisterSale(ms, "fac-1", "", 30);
        IndustryData.marketRegisterSale(ms, "fac-1", "town-9", 10);
        IndustryData.marketRegisterSale(ms, "fac-2", "", 5);
        assertEquals(45, IndustryData.marketSoldTotal(ms));
        assertEquals(40, IndustryData.marketSoldByFaction(ms, "fac-1"));
        assertEquals(5, IndustryData.marketSoldByFaction(ms, "fac-2"));
        // Per-town buckets are faction-scoped: fac-2's capital (town "") never lands in fac-1's.
        assertEquals(30, IndustryData.marketSoldByTown(ms, "fac-1", ""));
        assertEquals(10, IndustryData.marketSoldByTown(ms, "fac-1", "town-9"));
        assertEquals(5, IndustryData.marketSoldByTown(ms, "fac-2", ""));
        // The next day's anchor zeroes every counter and re-reads the anchor values.
        IndustryData.anchorMarketDay(ms, 6, 0.60, 1200, 0.5);
        assertEquals(6, IndustryData.marketDay(ms));
        assertEquals(0, IndustryData.marketSoldTotal(ms));
        assertEquals(0, IndustryData.marketSoldByFaction(ms, "fac-1"));
        assertEquals(0.60, IndustryData.marketStartPrice(ms), EPS);
        assertEquals(1200, IndustryData.marketStartQty(ms));
    }

    // ------------------------------------------------------------ annex / dissolution

    @Test
    void annexRemapsAndDissolutionRemovesTheBooks() {
        List<Map<String, Object>> stock = new ArrayList<>();
        List<Map<String, Object>> revenue = new ArrayList<>();
        List<Map<String, Object>> locals = new ArrayList<>();
        List<Map<String, Object>> pools = new ArrayList<>();
        IndustryData.stockEntry(stock, "town-1", "fac-1", "miner", true);
        IndustryData.revenueEntry(revenue, "town-1", "fac-1", "miner", 3, true);
        IndustryData.local(locals, "town-1", "fac-1", "miner", true);
        IndustryData.poolEntry(pools, "town-1", "fac-1", true);
        IndustryData.remapTown(stock, revenue, locals, pools, "town-1", "town-2", "fac-2");
        assertEquals("fac-2", String.valueOf(stock.get(0).get("factionId")));
        assertEquals("town-2", String.valueOf(locals.get(0).get("townId")));
        assertEquals("town-2", String.valueOf(pools.get(0).get("townId")));
        IndustryData.removeTown(stock, revenue, locals, pools, "town-2", "fac-2");
        assertTrue(stock.isEmpty() && revenue.isEmpty() && locals.isEmpty() && pools.isEmpty());
    }

    // ------------------------------------------------------------ town asset pools (§58)

    @Test
    void townPoolsCreditAndDrawWithoutGoingNegative() {
        List<Map<String, Object>> pools = new ArrayList<>();
        var p = IndustryData.poolEntry(pools, "", "fac-1", true);
        IndustryData.poolCredit(p, 50);
        IndustryData.poolCredit(p, 0);   // no-ops stay no-ops
        IndustryData.poolCredit(p, -5);
        assertEquals(50.0, IndustryData.poolBalance(p), EPS);
        assertEquals(20.0, IndustryData.poolDraw(p, 20), EPS);
        assertEquals(30.0, IndustryData.poolBalance(p), EPS);
        assertEquals(30.0, IndustryData.poolDraw(p, 999), EPS); // draws clamp at the balance
        assertEquals(0.0, IndustryData.poolBalance(p), EPS);
    }

    // ------------------------------------------------------------ shadow fallback (Divinity down)

    @Test
    void shadowFallbackPricesFromTheSnapshotAndMovesTheShadowSupply() {
        // The §56 sales beat's Divinity-down path, with the manager's exact arithmetic:
        // unit = mimicPrice × director.export-price-mult (0.5); the sale then exports
        // into the shadow, whose supply rise presses the next mimic price down.
        PriceBackupStore backup = new PriceBackupStore(new File("build/test-tmp"));
        backup.recordSnapshot(9, Map.of("COBBLESTONE",
                new PriceBackupStore.PricePoint(0.47, 5000, 0.3)), 7);
        Double mimic = backup.mimicPrice("COBBLESTONE");
        assertEquals(0.47, mimic, EPS);
        int qty = 100;
        double proceeds = qty * mimic * 0.5;
        assertEquals(23.5, proceeds, EPS);
        backup.shadowExport("COBBLESTONE", qty);
        assertEquals(5100.0, backup.shadowQty("COBBLESTONE"), EPS);
        Double after = backup.mimicPrice("COBBLESTONE");
        assertTrue(after < mimic); // supply rose, the mimic price eased — the shadow market adjusts too
        // An item the snapshot never knew prices at null: the sales beat holds the stock instead.
        assertNull(backup.mimicPrice("GRAVEL"));
    }
}
