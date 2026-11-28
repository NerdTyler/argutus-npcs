package com.argutus.npcs.build;

import org.bukkit.World;

/**
 * §35 (1.4.3) — the seed-diff oracle behind TerraformMath layer (b):
 * "what would the world generator naturally place at this exact
 * position, for this world's seed?" Site prep compares the live
 * block against that answer:
 *
 *   NATURAL — the live block is exactly what generation places
 *             there; the block is (as far as anyone can tell)
 *             untouched terrain.
 *   DIFFERS — generation places something else there; the block was
 *             placed or modified by someone. PROTECT.
 *   UNKNOWN — the oracle cannot answer for this position (chunk
 *             generation failed, unsupported world, oracle down).
 *             PROTECT — the oracle never guess-clears.
 *
 * Implementations must be conservative: a wrong NATURAL is the only
 * dangerous answer, so any internal doubt resolves to UNKNOWN or
 * DIFFERS, never to NATURAL.
 */
public interface NaturalTerrainOracle {

    enum Verdict { NATURAL, DIFFERS, UNKNOWN }

    /** Can this oracle answer at all for the given world right now? */
    boolean available(World world);

    /** The verdict for one block position. Never throws. */
    Verdict verdict(World world, int x, int y, int z);
}
