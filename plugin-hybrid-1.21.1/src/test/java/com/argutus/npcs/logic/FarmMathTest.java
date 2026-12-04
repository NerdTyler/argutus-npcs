package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §76 (NPCs 1.5.39) — FACTION FARM pins, including the mandatory
 * set: the plot inside the claim built + planted (geometry +
 * layout shape), the surplus exporter's reserve refusal, the
 * farm never sited outside claims, the switch-off identity, and
 * the away-work eligibility facts of the live capital (the
 * root-cause fix's contract).
 */
class FarmMathTest {

    // ------------------------------------------------------------ plot geometry

    @Test
    void plotGeometryIsTheBuiltShape() {
        assertEquals(42, FarmMath.soilCellCount());
        assertTrue(FarmMath.waterCell(4, 4));
        assertFalse(FarmMath.soilCell(4, 4));
        assertFalse(FarmMath.soilCell(0, 0)); // the fence ring is not soil
        assertEquals("WHEAT", FarmMath.cropForCell(2, 1));
        assertEquals("CARROTS", FarmMath.cropForCell(2, 3));
        assertEquals("POTATOES", FarmMath.cropForCell(2, 5));
        assertEquals("CARROTS", FarmMath.cropForCell(2, 6));
        assertEquals("WHEAT", FarmMath.cropForCell(2, 7));
        assertNull(FarmMath.cropForCell(2, 4)); // the channel grows nothing
        assertEquals("WHEAT_SEEDS", FarmMath.seedForCrop("WHEAT"));
        assertEquals("CARROT", FarmMath.seedForCrop("CARROTS"));
        assertEquals("POTATO", FarmMath.seedForCrop("POTATOES"));
    }

    /**
     * The recorded layout is BUILD-ONLY: dirt, fence, water — never
     * farmland, never a crop — so §60 maintenance can never bill a
     * harvest as damage, and the water channel is exactly one row.
     */
    @Test
    void farmLayoutCarriesNoCropsAndNoFarmland() {
        List<String> layout = Templates.layout("FARM", "republic");
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (String e : layout) counts.merge(e.substring(e.lastIndexOf(',') + 1), 1, Integer::sum);
        assertEquals(Map.of("DIRT", 123, "OAK_FENCE", 32, "WATER", 7), counts);
        assertFalse(counts.containsKey("FARMLAND"));
        assertFalse(counts.containsKey("WHEAT"));
        assertFalse(counts.containsKey("CARROTS"));
        assertFalse(counts.containsKey("POTATOES"));
        assertArrayEquals(new int[]{9, 9, 1}, Templates.footprint("FARM"));
    }

    /** The farm bill: dirt, fence, and one bucket per channel cell — every key concrete and postable. */
    @Test
    void farmBillIsConcreteAndComplete() {
        var bill = BuildMaterials.bill("FARM", "republic");
        assertEquals(Map.of("DIRT", 123, "OAK_FENCE", 32, "WATER_BUCKET", 7), bill);
        for (var e : bill.entrySet()) {
            var plan = MaterialVariants.planEntry("FARM", "republic", e.getKey(), e.getValue());
            assertTrue(plan.resolved(), e.getKey());
        }
    }

    // ------------------------------------------------------------ the want + the siting rule

    /** Switch off ⇒ no want, ever (behaviour identical to shipped 1.5.38). Switch on needs farmers and no standing/building farm. */
    @Test
    void wantFarmFollowsTheSwitch() {
        assertFalse(FarmMath.wantFarm(false, 5, false));
        assertFalse(FarmMath.wantFarm(true, 0, false));
        assertFalse(FarmMath.wantFarm(true, 5, true));
        assertTrue(FarmMath.wantFarm(true, 5, false));
    }

    /** A farm is never sited outside the faction's claims. */
    @Test
    void farmNeverSitedOutsideClaims() {
        assertTrue(FarmMath.siteCellAllowed(true));
        assertFalse(FarmMath.siteCellAllowed(false));
    }

    // ------------------------------------------------------------ the exporter reserve refusal (mandatory pin)

    /** The surplus exporter refuses food sales that would take the town below its food reserve target. */
    @Test
    void surplusExporterRefusesFoodSalesBelowTheReserve() {
        // Below reserve: nothing sells, however much is offered.
        assertEquals(0, FoodMath.surplusFoodQty(30, 140, 16));
        // Exactly at reserve: nothing sells.
        assertEquals(0, FoodMath.surplusFoodQty(140, 140, 16));
        // Above reserve: only the headroom sells.
        assertEquals(10, FoodMath.surplusFoodQty(150, 140, 16));
        assertEquals(16, FoodMath.surplusFoodQty(500, 140, 16));
        assertEquals(0, FoodMath.surplusFoodQty(500, 140, 0));
    }

    // ------------------------------------------------------------ away-work: the capital's real facts (root-cause contract)

    /**
     * The live capital's away-work fact set (verified on the server
     * 2026-12-01: modules on, Director away-work on, ACTIVE WORKER
     * farmers) simulates IF AND ONLY IF the record did not actually
     * produce live today. Through 1.5.38, doWork set the flag on
     * ENTRY — an embodied farmer who harvested nothing was excluded
     * anyway (and the pass then cleared every flag, masking it).
     * 1.5.39 sets the flag only on actual production; with that
     * fact, a zoned farmer whose farm never loaded simulates at
     * the shipped rates.
     */
    @Test
    void awayWorkLandsForAZonedFarmerWhoDidNotProduceLive() {
        assertEquals(AwayWorkMath.Exclusion.NONE, AwayWorkMath.exclusion(
                true, true, true, "ACTIVE", "FARMER", "FACTION", false, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.LIVE_WORKED, AwayWorkMath.exclusion(
                true, true, true, "ACTIVE", "FARMER", "FACTION", true, false, false, false));
        // The shipped farmer row, at the shipped efficiency — no new numbers.
        assertEquals(4, AwayWorkMath.yieldAmount(8, 0.5, 1.0, 1.0)); // WHEAT 8 × 0.5
        assertEquals(Map.of("WHEAT", 8, "CARROT", 4, "POTATO", 4), AwayWorkMath.defaultYieldTable("FARMER"));
    }
}
