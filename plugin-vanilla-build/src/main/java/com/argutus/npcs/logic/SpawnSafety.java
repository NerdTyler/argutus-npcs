package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Spawn safety (SPEC §36.7, NPCs 1.5.1 — Tyler's bugfix order
 * 2026-11-28 18:34 EST after Rowan the builder suffocated in a wall
 * 15 seconds after being hired). Pure logic — the runtime
 * (build/SpawnLocator) surveys the world through {@link Survey},
 * this class judges every candidate cell.
 *
 * THE BUG: every NPC spawn path in the plugin funnels through
 * NpcManager.spawn(), which materialised the Villager at the
 * record's raw anchor — for a fresh hire, the hiring player's exact
 * position. A player standing against (or inside the face of) a
 * wall handed the NPC a spawn cell inside solid rock, and vanilla
 * suffocation did the rest. No path ever checked the cell.
 *
 * THE FIX, in this class: a spawn cell is SAFE only when it has
 * solid ground underfoot, passable (non-solid) space at body and
 * head height, and no liquid in either body cell. resolve() walks
 * a deterministic candidate order around the target and returns
 * the first safe cell:
 *
 *   expanding horizontal rings (Chebyshev distance 0..radius);
 *   within a ring, level offsets in the order 0, +1, -1, +2, -2
 *   ("same Y first, then ±1, ±2" — the target's own column, ring 0,
 *   is therefore tried at all five levels before ring 1 opens);
 *   within one ring+level, cells scan dx ascending, then dz
 *   ascending (north-west corner of the ring first).
 *
 * Determinism is a feature: the same world always yields the same
 * spawn cell, so tests pin exact coordinates and a "the NPC
 * appeared over there" report is reproducible. resolve() returns
 * null when nothing in range is safe — the caller then falls back
 * to the world surface at the target column (still never a wall).
 *
 * The grace half of the fix also lives here as pure bookkeeping:
 * inGrace() is the window test, embedded() is the "is this entity
 * standing inside solid blocks" test the runtime runs each tick
 * during the window (terrain can shift after a clean resolve —
 * a piston, a placed block, a half-loaded chunk).
 */
public final class SpawnSafety {
    private SpawnSafety() {}

    /** Everything the resolver needs to know about one world, block-addressed. */
    public interface Survey {
        /** The block at (x,y,z) can be stood on (solid, non-hazard underfoot). */
        boolean solidGround(int x, int y, int z);
        /** The block at (x,y,z) lets a body occupy it (non-solid). Liquids report separately. */
        boolean passable(int x, int y, int z);
        /** The block at (x,y,z) is a liquid (water/lava) — never a spawn cell. */
        boolean liquid(int x, int y, int z);
    }

    /** A block cell: the NPC's feet stand at this y, on top of y-1. */
    public record Spot(int x, int y, int z) {}

    /** Level offsets in trial order: same level, one up, one down, two up, two down. */
    static final int[] LEVEL_ORDER = {0, 1, -1, 2, -2};

    /**
     * Every candidate cell around (x,y,z) in the documented trial
     * order, target first. Radius is clamped at 0 (column only).
     */
    public static List<Spot> candidates(int x, int y, int z, int radius) {
        int r = Math.max(0, radius);
        List<Spot> out = new ArrayList<>();
        for (int ring = 0; ring <= r; ring++) {
            for (int dy : LEVEL_ORDER) {
                for (int dx = -ring; dx <= ring; dx++) {
                    for (int dz = -ring; dz <= ring; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                        out.add(new Spot(x + dx, y + dy, z + dz));
                    }
                }
            }
        }
        return out;
    }

    /** A cell is safe to materialise in: ground below, open body + head, no liquid in the body. */
    public static boolean isSafe(Survey s, int x, int y, int z) {
        return s.solidGround(x, y - 1, z)
                && s.passable(x, y, z) && s.passable(x, y + 1, z)
                && !s.liquid(x, y, z) && !s.liquid(x, y + 1, z);
    }

    public static boolean isSafe(Survey s, Spot spot) {
        return isSafe(s, spot.x(), spot.y(), spot.z());
    }

    /**
     * The closest safe cell to (x,y,z) in the deterministic trial
     * order, or null when no candidate in radius is safe (the
     * caller falls back to the world surface — never a wall).
     */
    public static Spot resolve(Survey s, int x, int y, int z, int radius) {
        for (Spot c : candidates(x, y, z, radius)) {
            if (isSafe(s, c)) return c;
        }
        return null;
    }

    // ------------------------------------------------------------ grace window

    /** True while now is inside the post-spawn grace window. A non-positive window disables grace. */
    public static boolean inGrace(long spawnedAtMillis, long nowMillis, int graceSeconds) {
        return graceSeconds > 0 && nowMillis >= spawnedAtMillis
                && nowMillis - spawnedAtMillis < graceSeconds * 1000L;
    }

    /**
     * True when the entity whose feet stand at (x,y,z) is embedded:
     * body or head cell is not passable. (Liquid is NOT embedding —
     * drowning is a different death, and not this bug.)
     */
    public static boolean embedded(Survey s, int x, int y, int z) {
        return !s.passable(x, y, z) || !s.passable(x, y + 1, z);
    }
}
