package com.argutus.npcs.logic;

/**
 * Season math (ArgutusNPCs v1.1): a four-season year and the seasonal
 * multipliers over farming, caravans, bridges, underground fares and
 * migration.
 *
 * BINDING INVARIANT (Tyler): seasons ship DISABLED. Every multiplier
 * in this class returns exactly 1.0 when {@code enabled == false} —
 * the flag-off neutrality is a tested invariant, not a hope.
 *
 * Pure logic, tested.
 */
public final class SeasonMath {
    private SeasonMath() {}

    public enum Season { SPRING, SUMMER, AUTUMN, WINTER }

    /** Which season a world day falls in; the year is 4 equal seasons of daysPerSeason days. */
    public static Season seasonForDay(long dayIndex, int daysPerSeason) {
        int dps = Math.max(1, daysPerSeason);
        long idx = Math.floorMod(dayIndex, (long) dps * 4) / dps;
        return Season.values()[(int) idx];
    }

    /** Crops: spring flush, summer normal, autumn tapering, winter nearly dead. */
    public static double farmingMultiplier(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return switch (season) {
            case SPRING -> 1.15;
            case SUMMER -> 1.0;
            case AUTUMN -> 0.9;
            case WINTER -> 0.05;
        };
    }

    /** Roads are slow going in winter; other seasons are unmodified. */
    public static double caravanSpeedMultiplier(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return season == Season.WINTER ? 0.7 : 1.0;
    }

    /** Frozen water is walkable: bridge crossings get SAFER in winter (lower = safer). */
    public static double bridgeDangerMultiplier(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return season == Season.WINTER ? 0.6 : 1.0;
    }

    /** Ice undercuts the bridge premium in winter: fare caps drop. */
    public static double bridgeFareCapMultiplier(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return season == Season.WINTER ? 0.8 : 1.0;
    }

    /** Winter drives travelers underground: tunnel/subway fare demand rises. */
    public static double undergroundFareDemandMultiplier(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return season == Season.WINTER ? 1.25 : 1.0;
    }

    /** People move in spring and hunker down in winter. */
    public static double migrationSeasonFactor(Season season, boolean enabled) {
        if (!enabled) return 1.0;
        return switch (season) {
            case SPRING -> 1.3;
            case SUMMER, AUTUMN -> 1.0;
            case WINTER -> 0.6;
        };
    }

    /** True when the food stock runs out before winter arrives. */
    public static boolean foodRunsOutBeforeWinter(int daysOfFood, int daysUntilWinter) {
        return daysOfFood < daysUntilWinter;
    }

    /** Days of food the town must still find to reach winter fed (0 when covered). */
    public static int foodShortfallDays(int daysOfFood, int daysUntilWinter) {
        return Math.max(0, daysUntilWinter - daysOfFood);
    }

    /** Critical-stock warning: food on hand at or below the warning threshold. */
    public static boolean foodCritical(int daysOfFood, int warningThresholdDays) {
        return daysOfFood <= Math.max(0, warningThresholdDays);
    }
}
