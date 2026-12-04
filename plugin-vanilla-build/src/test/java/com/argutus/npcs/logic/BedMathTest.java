package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §75 (NPCs 1.5.38) — REAL BEDS pins: the template census, the bill
 * deltas, housing-math invariance, the migration record shapes, and
 * the §60 pair-aware bill. The world-touching halves (placement
 * facing, the boot pass itself) ride the shell and are exercised
 * live; everything decidable purely is pinned here.
 */
class BedMathTest {

    private static int pairs(String template) {
        return BedMath.bedPairs(Templates.layout(template, "republic")).size();
    }

    // ------------------------------------------------------------ census

    /** The full census: every registered bed pair in every template, per template. */
    @Test
    void templateCensusEveryBedPair() {
        assertEquals(1, pairs("CITIZEN_HOUSE"));
        assertEquals(1, pairs("HUT"));           // shares the house layout branch
        assertEquals(4, pairs("HOSPITAL"));      // the §66 ward
        assertEquals(4, pairs("APARTMENT_BLOCK")); // §68 (code truth: four pairs, not the comment's three)
        assertEquals(2, pairs("RULERS_SEAT"));
        assertEquals(6, pairs("HOTEL"));         // §69 (code truth: six pairs)
        int total = 0;
        for (String t : MaterialVariants.ALL_TEMPLATES) {
            int p = pairs(t);
            total += p;
            if (!Set.of("CITIZEN_HOUSE", "HUT", "HOSPITAL", "APARTMENT_BLOCK", "RULERS_SEAT", "HOTEL").contains(t)) {
                assertEquals(0, p, t + " has no registered beds");
            }
            // No layout anywhere carries wool bedding any more.
            for (String e : Templates.layout(t, "republic")) {
                assertFalse(e.endsWith("WHITE_WOOL") || e.endsWith("RED_WOOL"), t + " still lays wool: " + e);
            }
        }
        assertEquals(18, total);
    }

    /** Every pair runs along +x at y=1 in every shipped template: foot = lower x, facing EAST. */
    @Test
    void everyPairFacesEastFromItsFootAnchor() {
        for (String t : List.of("CITIZEN_HOUSE", "HUT", "HOSPITAL", "APARTMENT_BLOCK", "RULERS_SEAT", "HOTEL")) {
            for (BedMath.BedPair p : BedMath.bedPairs(Templates.layout(t, "republic"))) {
                assertEquals("RED_BED", p.material());
                assertEquals("EAST", p.facing(), t);
                assertEquals(p.foot().dx() + 1, p.head().dx(), t);
                assertEquals(1, p.foot().dy(), t);
            }
        }
    }

    // ------------------------------------------------------------ bills

    /** The exact per-template bill deltas of the conversion. */
    @Test
    void billDeltasPerTemplate() {
        assertEquals(1, BuildMaterials.bill("CITIZEN_HOUSE", "republic").get("RED_BED"));
        assertEquals(1, BuildMaterials.bill("HUT", "republic").get("RED_BED"));
        assertEquals(4, BuildMaterials.bill("HOSPITAL", "republic").get("RED_BED"));
        assertEquals(4, BuildMaterials.bill("APARTMENT_BLOCK", "republic").get("RED_BED"));
        assertEquals(2, BuildMaterials.bill("RULERS_SEAT", "republic").get("RED_BED"));
        assertEquals(6, BuildMaterials.bill("HOTEL", "republic").get("RED_BED"));
        // No bill anywhere carries the dead WOOL family key.
        for (String t : MaterialVariants.ALL_TEMPLATES) {
            assertFalse(BuildMaterials.bill(t, "republic").containsKey("WOOL"), t);
        }
        // The stall's awning wool is NOT a bed: it stays wool, as concrete bill keys.
        var stall = BuildMaterials.bill("MARKET_STALL", "republic");
        assertEquals(2, stall.get("WHITE_WOOL"));
        assertEquals(2, stall.get("RED_WOOL"));
        assertFalse(stall.containsKey("RED_BED"));
    }

    // ------------------------------------------------------------ housing math invariance

    /**
     * Housing math MUST NOT MOVE: the §52 unit counts and the capacity
     * formula's per-template terms are constants that never read layout
     * materials — and the conversion preserves pair COUNTS exactly
     * (the pre-1.5.38 wool-pair census equals the bed-pair census).
     */
    @Test
    void housingMathInvariance() {
        assertEquals(2, PropertyMath.unitsForTemplate("CITIZEN_HOUSE"));
        assertEquals(2, PropertyMath.unitsForTemplate("HUT"));
        assertEquals(6, PropertyMath.unitsForTemplate("APARTMENT_BLOCK"));
        assertEquals(1, PropertyMath.unitsForTemplate("RULERS_SEAT"));
        assertEquals(0, PropertyMath.unitsForTemplate("HOTEL"));
        // Pair-count preservation: beds per template == the wool pairs they replaced.
        assertEquals(1, pairs("CITIZEN_HOUSE")); // capacity term: 2 citizens per house — one bed, two sleepers by the formula, as shipped
        assertEquals(4, pairs("APARTMENT_BLOCK")); // capacity term +6 beds over 4 physical beds — formulaic, as shipped
    }

    // ------------------------------------------------------------ migration record shapes

    private static final List<String> HOUSE_OLD = List.of(
            "0,0,0,STONE_BRICKS", "1,1,1,RED_WOOL", "2,1,1,WHITE_WOOL", "3,0,0,STONE_BRICKS");
    private static final List<String> HOUSE_NEW = List.of(
            "0,0,0,STONE_BRICKS", "1,1,1,RED_BED", "2,1,1,RED_BED", "3,0,0,STONE_BRICKS");

    /** COMPLETE shape: a stored wool pair converts in place — same positions, same list order. */
    @Test
    void migrationConvertsAPairInPlace() {
        var found = BedMath.woolPairs(HOUSE_OLD);
        assertEquals(1, found.size());
        assertEquals(HOUSE_NEW, BedMath.replacePair(HOUSE_OLD, found.get(0)));
    }

    /** ACTIVE house-2 shape: the pair is found whatever half was placed; conversion is record-first. */
    @Test
    void migrationFindsThePairByTheRecordAlone() {
        var found = BedMath.woolPairs(HOUSE_OLD);
        assertEquals("1,1,1", found.get(0).foot().key()); // foot = lower x (the RED cell in the house layout)
        assertEquals("2,1,1", found.get(0).head().key());
        assertEquals("EAST", BedMath.facingOf(found.get(0).foot(), found.get(0).head()));
    }

    /** Idempotency: a converted record has no wool pairs — a second pass converts nothing. */
    @Test
    void migrationIsIdempotent() {
        assertTrue(BedMath.woolPairs(HOUSE_NEW).isEmpty());
        assertTrue(BedMath.woolPairs(BedMath.replacePair(HOUSE_OLD, BedMath.woolPairs(HOUSE_OLD).get(0))).isEmpty());
    }

    /** Non-bed wool is never a migration candidate: lone wool, same-colour pairs, non-adjacent wool. */
    @Test
    void migrationIgnoresNonBedWool() {
        assertTrue(BedMath.woolPairs(List.of("0,1,0,WHITE_WOOL")).isEmpty());
        assertTrue(BedMath.woolPairs(List.of("0,1,0,WHITE_WOOL", "1,1,0,WHITE_WOOL")).isEmpty());
        assertTrue(BedMath.woolPairs(List.of("0,1,0,WHITE_WOOL", "3,1,0,RED_WOOL")).isEmpty());
        assertTrue(BedMath.woolPairs(List.of("0,1,0,WHITE_WOOL", "0,2,0,RED_WOOL")).isEmpty()); // different y
        // The stall's awning split as a hypothetical record: two whites + two reds
        // in a row pair up as two "pairs" geometrically — but a stall is not a
        // BUILDING project with a bed layout; migration only runs on BUILDING
        // projects (shell), and a stall record never carries adjacent mixed pairs
        // because its layout has no wool at all (pinned in the census).
    }

    // ------------------------------------------------------------ §60 interplay

    /** A slept-in bed is INTACT: §60 compares material names only, and sleeping changes block state, never the material. */
    @Test
    void sleptInBedReadsIntact() {
        Map<String, String> recorded = Map.of("1,1,1", "RED_BED", "2,1,1", "RED_BED");
        Map<String, String> observed = Map.of("1,1,1", "RED_BED", "2,1,1", "RED_BED"); // post-sleep: same materials
        var diff = MaintenanceMath.diff(recorded, observed, Set.of("AIR", "SHORT_GRASS"));
        assertEquals(2, diff.intactKeys().size());
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.bill().isEmpty());
    }

    /** A missing bed pair bills ONE bed, not two; a lone missing half also bills one. */
    @Test
    void repairBillCountsAPairOnce() {
        Map<String, String> recorded = Map.of("1,1,1", "RED_BED", "2,1,1", "RED_BED");
        var both = MaintenanceMath.diff(recorded, Map.of("1,1,1", "AIR", "2,1,1", "AIR"), Set.of("AIR"));
        assertEquals(2, both.missing().size());
        assertEquals(Map.of("RED_BED", 1), both.bill());
        var half = MaintenanceMath.diff(recorded, Map.of("1,1,1", "AIR", "2,1,1", "RED_BED"), Set.of("AIR"));
        assertEquals(Map.of("RED_BED", 1), half.bill());
    }
}
