package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §60 citizen maintenance: the recorded block map is the design
 * truth — an intact world bills nothing, missing blocks bill at
 * their recorded materials, altered solids are damage but never
 * billed (hands off), unobserved positions are not damage, and
 * THE invariant: a position absent from the record is invisible
 * to maintenance, never in the bill whatever the world shows.
 * Plus entry parsing and the round-robin scan window.
 */
class MaintenanceMathTest {
    private static final Set<String> REPLACEABLE = Set.of("AIR", "CAVE_AIR", "SHORT_GRASS", "TALL_GRASS", "SNOW");

    private static Map<String, String> map(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test
    void intactWorldBillsNothing() {
        var recorded = map("0,0,0", "OAK_LOG", "1,0,0", "OAK_PLANKS", "0,1,0", "GLASS");
        var diff = MaintenanceMath.diff(recorded, map("0,0,0", "OAK_LOG", "1,0,0", "OAK_PLANKS", "0,1,0", "GLASS"), REPLACEABLE);
        assertEquals(0, diff.damageCount());
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.bill().isEmpty());
        assertEquals(List.of("0,0,0", "1,0,0", "0,1,0"), diff.intactKeys());
    }

    @Test
    void missingBlocksAreBilledAtTheirRecordedMaterials() {
        var recorded = map("0,0,0", "OAK_LOG", "1,0,0", "OAK_LOG", "2,0,0", "GLASS", "3,0,0", "OAK_PLANKS");
        // Two logs gone to air, the glass under vegetation (replaceable), the planks intact.
        var observed = map("0,0,0", "AIR", "1,0,0", "CAVE_AIR", "2,0,0", "SHORT_GRASS", "3,0,0", "OAK_PLANKS");
        var diff = MaintenanceMath.diff(recorded, observed, REPLACEABLE);
        assertEquals(3, diff.damageCount());
        assertEquals(3, diff.missing().size());
        assertEquals(Map.of("OAK_LOG", 2, "GLASS", 1), diff.bill());
        assertEquals(List.of("3,0,0"), diff.intactKeys());
        // Missing entries carry the recorded positions + materials, in record order.
        assertEquals(new MaintenanceMath.BlockEntry(0, 0, 0, "OAK_LOG"), diff.missing().get(0));
        assertEquals(new MaintenanceMath.BlockEntry(2, 0, 0, "GLASS"), diff.missing().get(2));
    }

    @Test
    void alteredSolidBlocksAreDamageButNeverBilled() {
        var recorded = map("0,0,0", "OAK_LOG", "1,0,0", "STONE_BRICKS");
        // A different solid stands where the log belongs (could be a player's block): counted, hands off.
        var diff = MaintenanceMath.diff(recorded, map("0,0,0", "COBBLESTONE", "1,0,0", "STONE_BRICKS"), REPLACEABLE);
        assertEquals(1, diff.damageCount());
        assertEquals(List.of("0,0,0"), diff.alteredKeys());
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.bill().isEmpty(), "altered positions are never billed — maintenance never replaces a solid block");
    }

    @Test
    void replaceabilityIsTheCallersSet() {
        var recorded = map("0,0,0", "OAK_PLANKS");
        // SHORT_GRASS observed: missing when the caller's set calls it replaceable, altered when it doesn't.
        assertEquals(1, MaintenanceMath.diff(recorded, map("0,0,0", "SHORT_GRASS"), REPLACEABLE).missing().size());
        var strict = MaintenanceMath.diff(recorded, map("0,0,0", "SHORT_GRASS"), Set.of("AIR"));
        assertEquals(List.of("0,0,0"), strict.alteredKeys());
        assertTrue(strict.bill().isEmpty());
    }

    @Test
    void unrecordedPositionsAreInvisibleToMaintenance() {
        var recorded = map("0,0,0", "OAK_LOG");
        // The world shows plenty elsewhere — a ruin at 9,9,9, air at 5,5,5 — none of it is in the record.
        var observed = map("0,0,0", "OAK_LOG", "9,9,9", "AIR", "5,5,5", "STONE", "-3,2,7", "AIR");
        var diff = MaintenanceMath.diff(recorded, observed, REPLACEABLE);
        assertEquals(0, diff.damageCount());
        assertTrue(diff.bill().isEmpty(), "a block not in the record is never in the bill");
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.alteredKeys().isEmpty());
    }

    @Test
    void unobservedRecordedPositionsAreNotDamage() {
        var recorded = map("0,0,0", "OAK_LOG", "1,0,0", "GLASS", "2,0,0", "STONE_BRICKS");
        // Only the first position was in a loaded chunk this pass; the rest are unknown, not broken.
        var diff = MaintenanceMath.diff(recorded, map("0,0,0", "AIR"), REPLACEABLE);
        assertEquals(1, diff.damageCount());
        assertEquals(Map.of("OAK_LOG", 1), diff.bill());
    }

    @Test
    void recordedAirIsNeverDamage() {
        var recorded = map("0,0,0", "AIR", "1,0,0", "CAVE_AIR");
        // Both-air: nothing. A solid standing on a recorded-air spot: still nothing — restoring it would mean removing a block.
        assertEquals(0, MaintenanceMath.diff(recorded, map("0,0,0", "AIR", "1,0,0", "CAVE_AIR"), REPLACEABLE).damageCount());
        var filled = MaintenanceMath.diff(recorded, map("0,0,0", "STONE", "1,0,0", "DIRT"), REPLACEABLE);
        assertEquals(0, filled.damageCount());
        assertTrue(filled.bill().isEmpty());
    }

    @Test
    void billOfAggregatesAndSkipsAir() {
        var entries = List.of(
                new MaintenanceMath.BlockEntry(0, 0, 0, "OAK_LOG"),
                new MaintenanceMath.BlockEntry(1, 0, 0, "OAK_LOG"),
                new MaintenanceMath.BlockEntry(2, 0, 0, "GLASS"),
                new MaintenanceMath.BlockEntry(3, 0, 0, "AIR"));
        assertEquals(Map.of("OAK_LOG", 2, "GLASS", 1), MaintenanceMath.billOf(entries));
        assertTrue(MaintenanceMath.billOf(List.of()).isEmpty());
    }

    @Test
    void parseEntryRoundTripsAndRejectsMalformed() {
        var e = MaintenanceMath.parseEntry("-3,12,40,WHITE_WOOL").orElseThrow();
        assertEquals(new MaintenanceMath.BlockEntry(-3, 12, 40, "WHITE_WOOL"), e);
        assertEquals("-3,12,40", e.key());
        assertEquals("-3,12,40,WHITE_WOOL", e.encode());
        assertTrue(MaintenanceMath.parseEntry("1,2,3").isEmpty());          // too few fields
        assertTrue(MaintenanceMath.parseEntry("1,2,3,").isEmpty());         // no material
        assertTrue(MaintenanceMath.parseEntry("a,b,c,OAK_LOG").isEmpty());  // non-numeric offsets
        assertTrue(MaintenanceMath.parseEntry("").isEmpty());
        assertTrue(MaintenanceMath.parseEntry(null).isEmpty());
    }

    @Test
    void scanWindowRoundRobinsAndRespectsTheCap() {
        assertEquals(new MaintenanceMath.Window(0, 4), MaintenanceMath.window(10, 0, 4));
        assertEquals(new MaintenanceMath.Window(8, 4), MaintenanceMath.window(10, 8, 4)); // wraps on the caller's walk
        assertEquals(new MaintenanceMath.Window(0, 3), MaintenanceMath.window(3, 9, 100)); // cursor wraps into range; count bounded by the building
        assertEquals(new MaintenanceMath.Window(0, 0), MaintenanceMath.window(0, 5, 4));    // empty building
        assertEquals(new MaintenanceMath.Window(0, 0), MaintenanceMath.window(10, 0, 0));   // cap 0 scans nothing
        assertEquals(2, MaintenanceMath.advanceCursor(10, 8, 4));
        assertEquals(4, MaintenanceMath.advanceCursor(10, 0, 4));
        assertEquals(0, MaintenanceMath.advanceCursor(0, 3, 4));
    }
}
