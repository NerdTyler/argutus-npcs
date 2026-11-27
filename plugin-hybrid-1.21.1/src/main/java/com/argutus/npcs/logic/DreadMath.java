package com.argutus.npcs.logic;

/**
 * Dread — the fear-tactics track for killing your OWN civilians
 * (SPEC §13 Q3 addendum, separate from atrocity). Low Dread motivates
 * (small rate bonus, slower strikes); past the threshold morale
 * inverts; at the Tyrant line the whole workforce stops.
 *
 * Anti-farm by construction: the rate bonus caps at +10%, each stack
 * costs a dead worker plus a replacement hire fee plus the lost
 * purse, and decay of 1/day means holding max buff needs ~1 kill/day
 * — the sustained buff costs more labor than it returns.
 */
public final class DreadMath {
    private DreadMath() {}

    /** Government tolerance: discipline states absorb more fear; consent states less. */
    public static int governmentThresholdModifier(String governmentId) {
        if (governmentId == null) return 0;
        return switch (governmentId.toLowerCase()) {
            case "fascist", "junta", "warband" -> 2;
            case "republic", "collective" -> -1;
            default -> 0;
        };
    }

    public static int effectiveThreshold(int baseThreshold, String governmentId) {
        return Math.max(0, baseThreshold + governmentThresholdModifier(governmentId));
    }

    public static int effectiveTyrantAt(int baseTyrantAt, String governmentId) {
        return Math.max(1, baseTyrantAt + governmentThresholdModifier(governmentId));
    }

    /** Work-rate bonus from fear: +2% per stack, hard cap +10%. */
    public static double rateBonus(int stacks) {
        return Math.min(0.10, Math.max(0, stacks) * 0.02);
    }

    /**
     * Strike-speed multiplier. At or below the threshold fear
     * suppresses strikes (x0.9 per stack, floor x0.6); above it,
     * morale inverts (x1.25 per EXCESS stack, ceiling x3.0).
     */
    public static double strikeMult(int stacks, int effectiveThreshold) {
        if (stacks <= 0) return 1.0;
        if (stacks <= effectiveThreshold) {
            return Math.max(0.6, Math.pow(0.9, stacks));
        }
        int excess = stacks - effectiveThreshold;
        return Math.min(3.0, Math.pow(1.25, excess));
    }

    public static int excessStacks(int stacks, int effectiveThreshold) {
        return Math.max(0, stacks - effectiveThreshold);
    }

    /** Daily quit probability per NPC from excess Dread (LOYAL NPCs roll first at runtime). */
    public static double dailyQuitChance(int stacks, int effectiveThreshold, double perExcessStack) {
        return Math.min(0.95, excessStacks(stacks, effectiveThreshold) * Math.max(0, perExcessStack));
    }

    /** Hazard-pay hire fee multiplier from excess Dread. */
    public static double hireFeeMult(int stacks, int effectiveThreshold) {
        return Math.pow(1.25, excessStacks(stacks, effectiveThreshold));
    }

    public static boolean isTyrant(int stacks, int effectiveTyrantAt) {
        return stacks >= Math.max(1, effectiveTyrantAt);
    }

    /** Dread decays one stack per daily reset. */
    public static int decayed(int stacks) {
        return Math.max(0, stacks - 1);
    }
}
