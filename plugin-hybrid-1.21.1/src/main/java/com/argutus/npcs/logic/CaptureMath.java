package com.argutus.npcs.logic;

/**
 * Prisoner-of-war math (ArgutusNPCs v1.1): capture rolls on defeat,
 * ransoms, escape chances, and the infamy price of executions.
 * Capture only ever happens when the defeated side's opponent runs a
 * capture policy — killing is the default of war; taking prisoners is
 * a choice. Rolls are passed in for determinism. Pure logic, tested.
 */
public final class CaptureMath {
    private CaptureMath() {}

    /** Extra infamy an execution earns beyond an ordinary kill (the atrocity ledger reads this). */
    public static final int EXECUTION_INFAMY = 2;

    /** Base capture chances: trained guards surrender-and-are-taken more readily than panicked civilians scatter. */
    public static double baseCaptureChance(boolean isGuard) {
        return isGuard ? 0.65 : 0.40;
    }

    /**
     * Capture roll: the defeated combatant is taken only if they were
     * actually defeated AND the attacker's policy is to capture. The
     * per-target chance (see baseCaptureChance) is decided by roll.
     */
    public static boolean captureRoll(boolean defeated, boolean attackerPolicyCapture,
                                      double captureChance, double roll) {
        if (!defeated || !attackerPolicyCapture) return false;
        return roll < Math.max(0, Math.min(1, captureChance));
    }

    /** Role ransom multiplier: guards are worth more than civilians, leaders most of all. */
    public static double roleMultiplier(String role) {
        if (role == null) return 1.0;
        return switch (role.toUpperCase()) {
            case "LEADER", "CAPTAIN" -> 3.0;
            case "GUARD" -> 1.5;
            default -> 1.0;
        };
    }

    /** Ransom for a prisoner: (base + perLevel × level) scaled by role, rounded to cents. */
    public static double ransomFor(String role, int level, double baseRansom, double perLevel) {
        double value = (Math.max(0, baseRansom) + Math.max(0, perLevel) * Math.max(0, level)) * roleMultiplier(role);
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * Daily escape probability: guard coverage strangles it (full
     * coverage cuts 80%), and thralls — watched, shackled, known —
     * escape at half the rate of an ordinary prisoner.
     */
    public static double escapeChance(double base, double guardCoverage, boolean isThrall) {
        double chance = Math.max(0, base)
                * (1.0 - 0.8 * Math.max(0, Math.min(1, guardCoverage)))
                * (isThrall ? 0.5 : 1.0);
        return Math.min(0.95, chance);
    }

    /**
     * Executions multiply atrocity by this factor's base of 1.0; the
     * caller adds EXECUTION_INFAMY extra infamy on top — executions
     * are remembered differently than battlefield kills.
     */
    public static double executionAtrocityMultiplier() {
        return 1.0;
    }
}
