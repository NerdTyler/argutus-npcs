package com.argutus.npcs.logic;

/**
 * §64 discovery trigger math (1.5.37, §64.10) — pure.
 *
 * Discovery is EVENT-driven (a player walking in), not a daily
 * beat: the trigger fires on join / chunk-crossing movement /
 * teleport / respawn, with the per-minute sweep as backstop.
 * The throttle is one scan per player per chunk per day — the
 * §64.3 "(once per player per day)" discipline, refined per
 * chunk so that walking INTO new ground always re-arms, while
 * standing or re-crossing ground already scanned today costs
 * one map lookup and no tile-entity sweep.
 *
 * The daily village watermark (TownStore.lastVillageDay) is
 * NEVER an input here: discovery must fire even — especially —
 * on a day whose daily beat has already run. That independence
 * is the fix; this class's signature is its pin.
 */
public final class VillageDiscoveryMath {
    private VillageDiscoveryMath() {}

    /** The throttle key for one scan footprint: world + chunk coords of the scan center. */
    public static String chunkKey(String world, int chunkX, int chunkZ) {
        return (world == null ? "" : world) + ":" + chunkX + ":" + chunkZ;
    }

    /** True when a move crosses a chunk boundary (the walk-in trigger's cheap filter). */
    public static boolean chunkChanged(int fromChunkX, int fromChunkZ, int toChunkX, int toChunkZ) {
        return fromChunkX != toChunkX || fromChunkZ != toChunkZ;
    }

    /**
     * May this player be scanned at this chunk today? Yes when
     * never scanned, when the day rolled since the last scan, or
     * when the chunk differs from the last scanned chunk. No for
     * a repeat of the same chunk on the same day (idempotence at
     * the trigger: registerVillage's own dedupe guards the rest).
     */
    public static boolean shouldScan(String lastKey, long lastDay, String key, long day) {
        if (key == null) return false;
        if (lastDay != day) return true;
        return !key.equals(lastKey);
    }
}
