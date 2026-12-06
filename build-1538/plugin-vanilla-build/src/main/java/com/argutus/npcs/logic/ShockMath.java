package com.argutus.npcs.logic;

import java.util.Random;

/**
 * Shocks (Tyler 2026-11-27): a small, seasons-INDEPENDENT event
 * engine. Rare, config-tuned, survivable: shocks test reserves,
 * they don't execute people. Hard caps live here: food loss
 * fraction, citizen deaths per event (default cap 1, config),
 * and NO claim deletion / player damage, ever — effects land on
 * state (health, food debt, route condition, caravans), never on
 * the world beyond the affected building's own manifest.
 */
public final class ShockMath {

    private ShockMath() {}

    public enum Shock { NONE, MINE_COLLAPSE, WAREHOUSE_FIRE, HARVEST_BLIGHT, FLOOD, CARAVAN_WRECK, WELL_CONTAMINATION }

    public static final double MAX_FOOD_LOSS_FRACTION = 0.25;

    /** Weighted pick; returns NONE when the daily roll misses (chance is per town per day). */
    public static Shock roll(Random rng, double dailyChance) {
        if (rng.nextDouble() >= Math.max(0, dailyChance)) return Shock.NONE;
        int w = rng.nextInt(100);
        if (w < 18) return Shock.MINE_COLLAPSE;
        if (w < 36) return Shock.WAREHOUSE_FIRE;
        if (w < 56) return Shock.HARVEST_BLIGHT;
        if (w < 72) return Shock.FLOOD;
        if (w < 88) return Shock.CARAVAN_WRECK;
        return Shock.WELL_CONTAMINATION;
    }

    /** Food lost to a blight/fire, as extra food units owed — hard-capped fraction of stock. */
    public static int foodLoss(int stockUnits, double fraction) {
        double f = Math.min(MAX_FOOD_LOSS_FRACTION, Math.max(0, fraction));
        return (int) Math.floor(Math.max(0, stockUnits) * f);
    }

    /** Citizen deaths from any single shock — hard cap (config shocks.max-citizen-deaths, default 1). */
    public static int citizenDeaths(int rolled, int cap) {
        return Math.max(0, Math.min(Math.max(0, cap), rolled));
    }

    /** Response spending mitigates damage: fraction of damage avoided, capped at 80%. */
    public static double responseMitigation(double spent, double fullReliefCost) {
        if (fullReliefCost <= 0) return 0;
        return Math.min(0.8, Math.max(0, spent) / fullReliefCost * 0.8);
    }

    /** Route condition damage from a flood (condition points 0..100 scale). */
    public static int floodRouteDamage() { return 25; }

    /** Health hit from well contamination (drift input, not a plague). */
    public static double wellHealthHit() { return -10.0; }
}
