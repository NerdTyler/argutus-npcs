package com.argutus.npcs.logic;

/**
 * NPC-faction seeding completeness (audit F-42): the phase9.seeded
 * flag may only be set when ALL intended seeds (seed-count) have
 * landed. A partial seed (e.g. 1 of 2 — the hybrid first-deploy
 * outcome) must keep the flag DOWN so the daily cycle retries and
 * lands the missing faction(s) on a later pass.
 */
public final class SeedMath {
    private SeedMath() {}

    /** True only when the tracked seeded-faction count covers the full intended seed-count. */
    public static boolean allSeedsLanded(int trackedSeeded, int seedCountWanted) {
        if (seedCountWanted <= 0) return true; // nothing intended: seeding is complete by definition
        return trackedSeeded >= seedCountWanted;
    }
}
