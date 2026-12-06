package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.NeedsMath.*;

/**
 * §45 (1.5.10): the Town Needs rollup math. The panel REPORTS needs
 * computed from the Director's own stores — these tests pin the
 * three sections' arithmetic: per-item shortfalls against a chest,
 * the remaining bill of a half-built project, food reserve days,
 * and the treasury obligation rollup.
 */
class NeedsMathTest {

    // ------------------------------------------------------------ materials: item needs

    @Test void stockedItemHasZeroMissing() {
        var needs = itemNeeds(Map.of("STONE_BRICKS", 40), Map.of("STONE_BRICKS", 64));
        assertEquals(1, needs.size());
        assertEquals(40, needs.get(0).need());
        assertEquals(64, needs.get(0).have());
        assertEquals(0, needs.get(0).missing());
        assertTrue(needs.get(0).met());
    }

    @Test void partialStockReportsTheGap() {
        var needs = itemNeeds(Map.of("OAK_LOG", 20), Map.of("OAK_LOG", 7));
        assertEquals(13, needs.get(0).missing());
        assertFalse(needs.get(0).met());
    }

    @Test void emptyChestMissesEverything() {
        var needs = itemNeeds(Map.of("GLASS", 4, "WOOL", 6), Map.of());
        assertEquals(2, needs.size());
        assertEquals(10, totalMissing(needs));
        // A null stock (chest not designated / not loaded) reads the same as an empty one.
        assertEquals(10, totalMissing(itemNeeds(Map.of("GLASS", 4, "WOOL", 6), null)));
    }

    @Test void unstockedItemReadsHaveZeroAndZeroNeedsAreSkipped() {
        var needs = itemNeeds(Map.of("IRON_INGOT", 8, "AIR", 0), Map.of("STONE_BRICKS", 99));
        assertEquals(1, needs.size(), "an item with need 0 is not a need");
        assertEquals("IRON_INGOT", needs.get(0).item());
        assertEquals(0, needs.get(0).have(), "stock of OTHER items never counts toward this one");
        assertEquals(8, needs.get(0).missing());
    }

    @Test void itemNeedsAreSortedByItemName() {
        var needs = itemNeeds(Map.of("WOOL", 6, "GLASS", 4, "OAK_LOG", 20), Map.of());
        assertEquals(List.of("GLASS", "OAK_LOG", "WOOL"), needs.stream().map(ItemNeed::item).toList());
    }

    // ------------------------------------------------------------ materials: remaining bill of an active project

    @Test void remainingBillCountsOnlyUnplacedEntries() {
        String[] entries = {"0,0,0,STONE_BRICKS", "1,0,0,STONE_BRICKS", "2,0,0,OAK_LOG", "3,0,0,STONE_BRICKS"};
        assertEquals(Map.of("STONE_BRICKS", 3, "OAK_LOG", 1), remainingBill(entries, 0));
        assertEquals(Map.of("STONE_BRICKS", 1, "OAK_LOG", 1), remainingBill(entries, 2), "placed entries are already drawn");
        assertEquals(Map.of(), remainingBill(entries, 4), "a finished project needs nothing more");
        assertEquals(Map.of(), remainingBill(entries, 99), "placed past the end is still nothing");
    }

    @Test void remainingBillCountsConsumeEntriesAndSkipsExcavation() {
        String[] entries = {"C:OAK_PLANKS", "R:12,64,-3", "C:IRON_INGOT", "5,1,5,GLASS"};
        assertEquals(Map.of("OAK_PLANKS", 1, "IRON_INGOT", 1, "GLASS", 1), remainingBill(entries, 0),
                "shipbuild C: entries draw; tunnel R: entries only clear");
    }

    @Test void remainingBillIgnoresMalformedEntries() {
        String[] entries = {"", "garbage", "1,2,3", "1,2,3,", "C:", null};
        assertEquals(Map.of(), remainingBill(entries, 0));
        assertEquals(Map.of(), remainingBill(null, 0));
    }

    // ------------------------------------------------------------ food: reserve days

    @Test void reserveDaysFloorsAndHandlesEdges() {
        assertEquals(5, reserveDays(10, 2), "an exact division is exact");
        assertEquals(4, reserveDays(9, 2), "a partial day is not a day of reserve");
        assertEquals(0, reserveDays(0, 2), "an empty chest with mouths to feed is zero days");
        assertEquals(Integer.MAX_VALUE, reserveDays(50, 0), "no mouths = no drain = unbounded");
        assertEquals(Integer.MAX_VALUE, reserveDays(0, 0), "no mouths and no stock is still no drain");
    }

    // ------------------------------------------------------------ money: obligations

    @Test void obligationRollupSumsAndHeadroomSigns() {
        var obs = List.of(new Obligation("wages", 120), new Obligation("claims", 100), new Obligation("materials", 30));
        assertEquals(250, totalObligations(obs));
        assertEquals(750, headroom(1000, obs), "balance above the obligations is headroom");
        assertEquals(-50, headroom(200, obs), "balance below them is a shortfall, signed");
        assertEquals(0, totalObligations(List.of()));
        assertEquals(500, headroom(500, List.of()), "no obligations: the whole balance is headroom");
    }

    @Test void shortfallPricingUsesTheDirectorsFormula() {
        // directorSecureHousing: units × 2.0, capped at the material-contract cap.
        assertEquals(60, priceShortfall(Map.of("STONE_BRICKS", 30), 2.0, 200));
        assertEquals(200, priceShortfall(Map.of("STONE_BRICKS", 500), 2.0, 200), "the cap binds, as the Director's contracts are capped");
        assertEquals(0, priceShortfall(Map.of(), 2.0, 200), "no shortfall, no spend");
        assertEquals(0, priceShortfall(null, 2.0, 200));
    }

    @Test void claimQueueCostIsOneClaimCostEach() {
        assertEquals(150, claimQueueCost(3, 50));
        assertEquals(0, claimQueueCost(0, 50));
        assertEquals(0, claimQueueCost(-2, 50), "a corrupt negative queue never prices negative");
    }

    // ------------------------------------------------------------ the report verdict

    private static Report report(List<ProjectNeed> active, List<ProjectNeed> queued, FoodNeed food, MoneyNeed money) {
        // §66 (1.5.24): the care section rides the report; the verdict tests below
        // pin that care NEVER gates allMet (the settled recovery law).
        return new Report("Town", "Faction", active, queued, food, money,
                new CareNeed(0, 0, false, false, 0, false, false, ""));
    }

    @Test void allMetWhenStockedFedAndCovered() {
        var stocked = new ProjectNeed("CITIZEN_HOUSE", "QUEUED",
                itemNeeds(Map.of("OAK_LOG", 20), Map.of("OAK_LOG", 20)));
        var r = report(List.of(), List.of(stocked),
                new FoodNeed(40, 4, 10, List.of()),
                new MoneyNeed(true, 1000, List.of(new Obligation("wages", 100))));
        assertTrue(r.allMet());
        assertEquals(0, r.totalMissingUnits());
    }

    // §66 (1.5.24): care is REPORTED, never gated — a town with no hospital and
    // citizens abed still reads allMet when stocked, fed and covered (the
    // settled recovery law: no hospital is viable, just slower and more fragile).
    @Test void careNeverGatesAllMet() {
        var stocked = new ProjectNeed("CITIZEN_HOUSE", "QUEUED",
                itemNeeds(Map.of("OAK_LOG", 20), Map.of("OAK_LOG", 20)));
        var r = new Report("Town", "Faction", List.of(), List.of(stocked),
                new FoodNeed(40, 4, 10, List.of()),
                new MoneyNeed(true, 1000, List.of()),
                new CareNeed(0, 0, false, false, 3, false, false, ""));
        assertTrue(r.allMet(), "three citizens abed and no hospital anywhere — still allMet");
        assertEquals(3, r.care().injuredCitizens());
        assertFalse(r.care().anyCare());
    }

    @Test void anyShortfallBreaksAllMet() {
        var short_ = new ProjectNeed("CITIZEN_HOUSE", "ACTIVE",
                itemNeeds(Map.of("OAK_LOG", 20), Map.of("OAK_LOG", 19)));
        var fed = new FoodNeed(40, 4, 10, List.of());
        var covered = new MoneyNeed(true, 1000, List.of());
        assertFalse(report(List.of(short_), List.of(), fed, covered).allMet(), "one missing log is a need");
        assertEquals(1, report(List.of(short_), List.of(), fed, covered).totalMissingUnits());

        var hungry = new FoodNeed(3, 4, 0, List.of());
        assertFalse(report(List.of(), List.of(), hungry, covered).allMet(), "under a day of food is a need");

        var broke = new MoneyNeed(true, 50, List.of(new Obligation("wages", 100)));
        assertFalse(report(List.of(), List.of(), fed, broke).allMet(), "an uncovered obligation is a need");

        var unread = new MoneyNeed(false, 0, List.of(new Obligation("wages", 100)));
        assertTrue(report(List.of(), List.of(), fed, unread).allMet(),
                "an unreadable treasury never fabricates a money need");
    }

    @Test void projectShortfallMapFeedsTheContractPrice() {
        var p = new ProjectNeed("SMITHY", "QUEUED",
                itemNeeds(Map.of("STONE_BRICKS", 60, "IRON_INGOT", 8), Map.of("STONE_BRICKS", 25)));
        assertEquals(Map.of("STONE_BRICKS", 35, "IRON_INGOT", 8), p.shortfall());
        assertEquals(86, priceShortfall(p.shortfall(), 2.0, 200));
        assertFalse(p.fullyStocked());
    }

    @Test void contractLineRemainingClampsAtZero() {
        assertEquals(23, new ContractLine("BREAD", 54, 31, 108).remaining());
        assertEquals(0, new ContractLine("BREAD", 54, 60, 108).remaining(), "over-delivery never goes negative");
    }
}
