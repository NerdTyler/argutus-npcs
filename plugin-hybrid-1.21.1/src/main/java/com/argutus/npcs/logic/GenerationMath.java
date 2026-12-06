package com.argutus.npcs.logic;

/**
 * Generations & family math (ArgutusNPCs v1.1): life stages, births,
 * inheritance of trait and faith, life expectancy, pensions, and how
 * each life stage weighs into population tiers and the labor pool.
 * Pure logic, tested. Rolls are passed in (0..1) so every outcome is
 * deterministic under test.
 */
public final class GenerationMath {
    private GenerationMath() {}

    public enum LifeStage { CHILD, ADULT, ELDER }

    /** Stage boundaries are config ages in days: child below childDays, elder from elderDays. */
    public static LifeStage stageFor(int ageDays, int childDays, int elderDays) {
        int child = Math.max(0, childDays);
        int elder = Math.max(child, elderDays);
        if (ageDays < child) return LifeStage.CHILD;
        if (ageDays >= elder) return LifeStage.ELDER;
        return LifeStage.ADULT;
    }

    /**
     * A birth happens only when the household can support it: housed,
     * fed, stable (no unpaid wages, no active strike) and an adult
     * pair present. Then the config base chance decides by roll.
     */
    public static boolean birthChance(boolean housed, boolean fed, boolean stable, boolean adultPair,
                                      double configBase, double randomRoll) {
        if (!housed || !fed || !stable || !adultPair) return false;
        return randomRoll < clamp01(configBase);
    }

    /** Child inherits a parent's trait: 45% A, 45% B, 10% NONE (a fresh personality). */
    public static Traits inheritTrait(Traits traitA, Traits traitB, double roll) {
        if (roll >= 0.90) return Traits.NONE;
        Traits pick = roll < 0.45 ? traitA : traitB;
        if (pick == null) pick = roll < 0.45 ? traitB : traitA;
        return pick == null ? Traits.NONE : pick;
    }

    /**
     * Child's faith: the household's primary faith (A) usually wins;
     * roll &lt; 0.35 takes B's faith, and a small 5% tail converts to
     * NONE (the child drifts from both).
     */
    public static String inheritFaith(String faithA, String faithB, double roll) {
        if (roll < 0.05) return "NONE";
        String pick = roll < 0.35 ? faithB : faithA;
        if (pick == null || pick.isBlank()) pick = roll < 0.35 ? faithA : faithB;
        return (pick == null || pick.isBlank()) ? "NONE" : pick;
    }

    /** Life expectancy scales with health: 100 health = 1.5x base, 50 = base, 0 = half. */
    public static int lifeExpectancyDays(double baseDays, double healthScore) {
        double health = Math.max(0, Math.min(100, healthScore));
        return (int) Math.round(Math.max(0, baseDays) * (0.5 + health / 100.0));
    }

    /** Pension paid to an elder: a configured fraction of the base wage, rounded to cents. */
    public static double pensionAmount(double baseWage, double fraction) {
        return Math.round(Math.max(0, baseWage) * clamp01(fraction) * 100.0) / 100.0;
    }

    /** Tier weight: children count fractionally toward population tiers; adults and elders count full. */
    public static double populationTierWeight(LifeStage stage, double childFraction) {
        if (stage == LifeStage.CHILD) return clamp01(childFraction);
        return 1.0;
    }

    /** Only adults work. Elders count for tiers (above) but draw pensions instead of wages. */
    public static boolean countsForLabor(LifeStage stage) {
        return stage == LifeStage.ADULT;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
}
