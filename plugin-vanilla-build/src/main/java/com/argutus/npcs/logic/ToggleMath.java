package com.argutus.npcs.logic;

/**
 * Per-faction NPC toggle (Tyler 2026-11-27): pure rules for the
 * graceful wind-down. Turning NPCs OFF never deletes a citizen and
 * never burns a purse: citizens emigrate over the wind-down window
 * with wages PAID OUT from the treasury first; whatever the treasury
 * cannot cover becomes recorded debt on the faction's ledger.
 */
public final class ToggleMath {

    private ToggleMath() {}

    /** Anti-flap cooldown between toggles. */
    public static boolean canToggle(long lastToggleDay, long today, int cooldownDays) {
        if (lastToggleDay < 0) return true;
        return today - lastToggleDay >= Math.max(0, cooldownDays);
    }

    /** Citizens leaving today: spread the population over the wind-down window. */
    public static int windDownBatch(int remaining, int daysLeft) {
        if (remaining <= 0) return 0;
        if (daysLeft <= 0) return remaining;
        return Math.max(1, (int) Math.ceil((double) remaining / daysLeft));
    }

    /** Result of paying a departing citizen's owed wages from a treasury. */
    public record Payout(double paid, double debt) {}

    /** Pay what the treasury can cover; the rest is recorded debt (never forgiven, never burned). */
    public static Payout windDownPayout(double treasury, double owed) {
        if (owed <= 0) return new Payout(0, 0);
        double paid = Math.min(Math.max(0, treasury), owed);
        return new Payout(paid, owed - paid);
    }

    /** Migration destinations: NPCs-off factions NEVER receive migrants. */
    public static boolean destinationEligible(boolean npcsEnabled) {
        return npcsEnabled;
    }

    /** Tier progression halts while off; earned tiers/claims are grandfathered (never stripped). */
    public static boolean tierProgressionAllowed(boolean npcsEnabled) {
        return npcsEnabled;
    }
}
