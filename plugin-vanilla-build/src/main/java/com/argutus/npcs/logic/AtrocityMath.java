package com.argutus.npcs.logic;

/**
 * Atrocity / civilian-kill punishment math (SPEC §13 Q3 addendum).
 * Pure logic, tested. A civilian is any citizen or worker except a
 * Guard. Killing one (by a player of a different owner/faction)
 * records an atrocity: reparation, infamy, and at the threshold,
 * outlaw status.
 */
public final class AtrocityMath {
    private AtrocityMath() {}

    /** Reparation for a kill, halved for each prior kill of the same owner's NPCs inside the window. */
    public static double reparation(double base, int priorKillsInWindow) {
        if (base <= 0) return 0;
        int k = Math.max(0, priorKillsInWindow);
        return Math.round(base * Math.pow(0.5, k) * 100.0) / 100.0;
    }

    /** Infamy decays by one point per full decay period elapsed. */
    public static int decayedInfamy(int infamy, long lastDecayMillis, long nowMillis, int decayDays) {
        if (infamy <= 0) return 0;
        if (decayDays <= 0) return infamy;
        long periods = Math.max(0, (nowMillis - lastDecayMillis) / (decayDays * 86_400_000L));
        return (int) Math.max(0, infamy - periods);
    }

    /** Milliseconds of decay credit consumed by the decay actually applied (for watermark updates). */
    public static long decayPeriodsConsumed(int infamyBefore, int infamyAfter, long lastDecayMillis, long nowMillis, int decayDays) {
        int applied = Math.max(0, infamyBefore - infamyAfter);
        return applied * decayDays * 86_400_000L;
    }

    public static boolean isOutlaw(int infamy, int threshold) {
        return infamy >= Math.max(1, threshold);
    }

    public static long outlawUntil(long nowMillis, int outlawDays) {
        return nowMillis + Math.max(0, outlawDays) * 86_400_000L;
    }

    public static boolean outlawActive(long outlawUntilMillis, long nowMillis) {
        return outlawUntilMillis > nowMillis;
    }

    /** A kill counts as an atrocity only cross-owner and never against a Guard (a combatant). */
    public static boolean isAtrocity(boolean victimIsGuard, boolean sameOwner, boolean victimOwnerOutlaw, boolean warExemption, boolean atWar) {
        if (victimIsGuard) return false;
        if (sameOwner) return false;
        if (victimOwnerOutlaw) return false; // the outlaw's people forfeited protection with them
        if (warExemption && atWar) return false;
        return true;
    }
}
