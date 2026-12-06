package com.argutus.npcs.logic;

/**
 * Worker cadence math. A worker performs one work action per cooldown
 * period; the cooldown is derived from the effective rate fraction so a
 * worker at the locked 28% fraction acts roughly 28% as often as the
 * reference player cadence. Pure logic, tested.
 */
public final class WorkMath {
    private WorkMath() {}

    /** Reference player cadence: one harvest/break action per this many seconds of active work. */
    public static final double PLAYER_ACTION_SECONDS = 4.0;

    /** Seconds between a worker's actions at the given effective rate fraction (clamped). */
    public static double actionCooldownSeconds(double effectiveRateFraction) {
        double f = Math.max(0.05, Math.min(0.50, effectiveRateFraction));
        return PLAYER_ACTION_SECONDS / f;
    }

    /** Whole ticks between actions (Bukkit scheduler units), minimum 20 (1s). */
    public static int actionCooldownTicks(double effectiveRateFraction) {
        return Math.max(20, (int) Math.round(actionCooldownSeconds(effectiveRateFraction) * 20.0));
    }

    /** Blocks a builder places per hour at the config rate, scaled by the modifier rate multiplier. */
    public static int builderBlocksPerHour(int configBlocksPerHour, double rateMult) {
        return Math.max(1, (int) Math.round(configBlocksPerHour * Math.max(0.1, Math.min(1.5, rateMult))));
    }

    /** Ticks between builder block placements to hit blocksPerHour. */
    public static int builderPlacementTicks(int configBlocksPerHour, double rateMult) {
        int perHour = builderBlocksPerHour(configBlocksPerHour, rateMult);
        return Math.max(10, (int) Math.round(72000.0 / perHour));
    }

    /** Fisher catch chance per action (station fishing is deliberately modest). */
    public static double fisherCatchChance(double effectiveRateFraction) {
        return Math.max(0.05, Math.min(0.60, effectiveRateFraction * 1.2));
    }
}
