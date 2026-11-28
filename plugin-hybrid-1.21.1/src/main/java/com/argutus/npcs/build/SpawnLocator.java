package com.argutus.npcs.build;

import com.argutus.npcs.logic.SpawnSafety;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * Spawn safety runtime adapter (SPEC §36.7, NPCs 1.5.1). Thin
 * Bukkit shell over logic/SpawnSafety: surveys the live world,
 * resolves a safe standing cell near a requested spawn/return
 * target, and answers the grace check's "is this entity embedded"
 * question. All judgement lives in the pure logic class; this
 * class only reads blocks.
 *
 * Passability mirrors Bukkit's own solidity: a block a body can
 * occupy is one whose material is not solid. Liquids are not
 * solid in Bukkit, so the survey reports them separately and the
 * logic rejects them as spawn cells. Magma is excluded as ground
 * (it burns); every other solid block — slabs, stairs, leaves —
 * is fair footing.
 */
public final class SpawnLocator {
    private SpawnLocator() {}

    private static SpawnSafety.Survey survey(World w) {
        return new SpawnSafety.Survey() {
            @Override public boolean solidGround(int x, int y, int z) {
                Material m = w.getBlockAt(x, y, z).getType();
                return m.isSolid() && m != Material.MAGMA_BLOCK;
            }
            @Override public boolean passable(int x, int y, int z) {
                return !w.getBlockAt(x, y, z).getType().isSolid();
            }
            @Override public boolean liquid(int x, int y, int z) {
                return w.getBlockAt(x, y, z).isLiquid();
            }
        };
    }

    /**
     * Resolve the location an NPC should actually materialise (or
     * be returned) at: the closest safe cell to the target in
     * SpawnSafety's deterministic order, centred on the cell with
     * the target's facing preserved. When nothing in radius is
     * safe, falls back to the world surface at the target column —
     * open sky beats inside a wall, always. Never returns null
     * for a worlded target.
     */
    public static Location resolveSafe(Location target, int radius) {
        if (target == null || target.getWorld() == null) return target;
        World w = target.getWorld();
        SpawnSafety.Spot spot = SpawnSafety.resolve(survey(w),
                target.getBlockX(), target.getBlockY(), target.getBlockZ(), radius);
        if (spot != null) {
            return new Location(w, spot.x() + 0.5, spot.y(), spot.z() + 0.5,
                    target.getYaw(), target.getPitch());
        }
        int top = w.getHighestBlockYAt(target.getBlockX(), target.getBlockZ());
        return new Location(w, target.getBlockX() + 0.5, top + 1.0, target.getBlockZ() + 0.5,
                target.getYaw(), target.getPitch());
    }

    /** Grace-check predicate: is the entity standing at loc embedded in solid blocks? */
    public static boolean embedded(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        return SpawnSafety.embedded(survey(loc.getWorld()),
                loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }
}
