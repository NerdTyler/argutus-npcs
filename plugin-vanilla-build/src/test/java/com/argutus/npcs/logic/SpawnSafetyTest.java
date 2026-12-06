package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.SpawnSafety.*;

/**
 * §36.7 (NPCs 1.5.1, Tyler bugfix order 2026-11-28): spawn safety.
 * The inviolable rules under test: an open target resolves to
 * itself, a target inside a wall resolves to the nearest open
 * candidate in the documented deterministic order, a buried target
 * pops up before it searches sideways, liquid and groundless cells
 * are never safe, a fully solid search volume yields the null
 * fallback signal, and the grace bookkeeping (window + embedded)
 * behaves at its boundaries.
 */
class SpawnSafetyTest {

    /** Block-addressed fake world: two sets, exactly the adapter's semantics (liquids are not solid). */
    private static final class FakeWorld implements Survey {
        private final Set<String> solid = new HashSet<>();
        private final Set<String> liquid = new HashSet<>();

        private static String k(int x, int y, int z) { return x + "," + y + "," + z; }

        FakeWorld block(int x, int y, int z) { solid.add(k(x, y, z)); return this; }
        FakeWorld water(int x, int y, int z) { liquid.add(k(x, y, z)); return this; }

        /** A solid floor whose top surface is at level y, spanning [-r..r] on both axes. */
        FakeWorld floor(int y, int r) {
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) block(x, y, z);
            return this;
        }

        /** A solid column at (x,z) from y0 to y1 inclusive. */
        FakeWorld column(int x, int z, int y0, int y1) {
            for (int y = y0; y <= y1; y++) block(x, y, z);
            return this;
        }

        @Override public boolean solidGround(int x, int y, int z) { return solid.contains(k(x, y, z)); }
        @Override public boolean passable(int x, int y, int z) { return !solid.contains(k(x, y, z)); }
        @Override public boolean liquid(int x, int y, int z) { return liquid.contains(k(x, y, z)); }
    }

    // ------------------------------------------------ the resolver

    @Test void openGroundReturnsTarget() {
        FakeWorld w = new FakeWorld().floor(63, 8);
        assertEquals(new Spot(0, 64, 0), resolve(w, 0, 64, 0, 5));
        assertTrue(isSafe(w, 0, 64, 0));
    }

    @Test void targetInsideWallReturnsNearestOpenCandidate() {
        // Rowan's case: the spawn cell is inside a tall solid column on an open floor.
        FakeWorld w = new FakeWorld().floor(63, 8).column(0, 0, 60, 72);
        assertFalse(isSafe(w, 0, 64, 0));
        // Ring 0 fails at every level; ring 1, same level, scans dx then dz ascending.
        assertEquals(new Spot(-1, 64, -1), resolve(w, 0, 64, 0, 5));
    }

    @Test void buriedTargetPopsUpBeforeSearchingSideways() {
        // One block at feet level: the +1 level of the same column wins over every ring-1 cell.
        FakeWorld w = new FakeWorld().floor(63, 8).block(0, 64, 0);
        assertEquals(new Spot(0, 65, 0), resolve(w, 0, 64, 0, 5));
    }

    @Test void liquidCellIsNeverSafe() {
        FakeWorld w = new FakeWorld().floor(63, 8).water(0, 64, 0).water(0, 65, 0);
        assertFalse(isSafe(w, 0, 64, 0));
        assertEquals(new Spot(-1, 64, -1), resolve(w, 0, 64, 0, 5));
    }

    @Test void groundlessCellIsNeverSafe() {
        FakeWorld w = new FakeWorld().block(2, 63, 0); // a single footing, two cells east
        assertFalse(isSafe(w, 0, 64, 0));
        assertEquals(new Spot(2, 64, 0), resolve(w, 0, 64, 0, 5));
    }

    @Test void fullySolidVolumeReturnsNullFallbackSignal() {
        FakeWorld w = new FakeWorld();
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) w.column(x, z, 60, 70);
        assertNull(resolve(w, 0, 64, 0, 5));
    }

    @Test void candidateOrderIsDeterministicAndDocumented() {
        List<Spot> col = candidates(0, 64, 0, 0);
        assertEquals(List.of(
                new Spot(0, 64, 0), new Spot(0, 65, 0), new Spot(0, 63, 0),
                new Spot(0, 66, 0), new Spot(0, 62, 0)), col);
        List<Spot> ring1 = candidates(0, 64, 0, 1);
        assertEquals(new Spot(-1, 64, -1), ring1.get(5)); // ring 1 opens at its NW corner, same level
        FakeWorld w = new FakeWorld().floor(63, 8).column(0, 0, 60, 72);
        assertEquals(resolve(w, 0, 64, 0, 5), resolve(w, 0, 64, 0, 5)); // stable across calls
    }

    // ------------------------------------------------ grace bookkeeping

    @Test void graceWindowBoundaries() {
        assertTrue(inGrace(1_000, 1_000, 10));
        assertTrue(inGrace(1_000, 10_999, 10));
        assertFalse(inGrace(1_000, 11_000, 10));  // window is [start, start+10s)
        assertFalse(inGrace(1_000, 5_000, 0));    // disabled window
        assertFalse(inGrace(5_000, 1_000, 10));   // clock skew never grants grace
    }

    @Test void embeddedMeansBodyOrHeadInsideSolid() {
        FakeWorld open = new FakeWorld().floor(63, 8);
        assertFalse(embedded(open, 0, 64, 0));
        FakeWorld bodyWall = new FakeWorld().floor(63, 8).block(0, 64, 0);
        assertTrue(embedded(bodyWall, 0, 64, 0));
        FakeWorld headWall = new FakeWorld().floor(63, 8).block(0, 65, 0);
        assertTrue(embedded(headWall, 0, 64, 0));
        FakeWorld pool = new FakeWorld().floor(63, 8).water(0, 64, 0);
        assertFalse(embedded(pool, 0, 64, 0)); // drowning is not embedding
    }
}
