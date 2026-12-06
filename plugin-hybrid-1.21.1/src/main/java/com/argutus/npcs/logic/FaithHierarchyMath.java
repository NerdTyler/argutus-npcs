package com.argutus.npcs.logic;

/**
 * The hierarchy rule (FAITH-SPEC §F10, Tyler's design lock):
 * THEOCRACY = the faith rules the state. FASCIST = the state rules
 * the faith. The distinction is MECHANICAL, not cosmetic — founding
 * privilege, constraint direction, synergy strength, switching ease
 * and holy-war authority all differ, and the anti-dilution rule
 * keeps the Theocracy's three exclusives exclusive. Pure logic.
 */
public final class FaithHierarchyMath {
    private FaithHierarchyMath() {}

    public enum TenetConflictOutcome { CENSURE, SCHISM_ROLL, FRICTION_ONLY }
    public enum HolyWarAuthority { FAITH, STATE_ONLY, NONE }

    /** Exclusivity flag 1: free faith-founding at faction creation belongs to Theocracy ALONE. */
    public static boolean freeFoundingExclusive(String governmentId) {
        return governmentId != null && governmentId.equalsIgnoreCase("theocracy");
    }

    /** Exclusivity flag 2: only a Theocracy's faith can constrain (censure) its ruler. */
    public static boolean faithCanConstrainRuler(String governmentId) {
        return freeFoundingExclusive(governmentId);
    }

    /**
     * What happens when a state action violates the state faith's
     * tenets: Theocracy → priesthood CENSURE (strike pressure +
     * legitimacy/coup pressure — the god outranks the leader);
     * Fascist → the tenets are "reinterpreted": a schism roll (true
     * believers split off as a heresy rather than bind the state);
     * everyone else → friction only.
     */
    public static TenetConflictOutcome tenetConflictOutcome(String governmentId) {
        if (governmentId == null) return TenetConflictOutcome.FRICTION_ONLY;
        return switch (governmentId.toLowerCase()) {
            case "theocracy" -> TenetConflictOutcome.CENSURE;
            case "fascist" -> TenetConflictOutcome.SCHISM_ROLL;
            default -> TenetConflictOutcome.FRICTION_ONLY;
        };
    }

    /** Fascist switching is EASIER: decree + a shorter cooldown (config 14d vs the standard 30d) — the church serves at the state's pleasure. */
    public static int switchCooldownDays(String governmentId, int standardDays, int fascistDays) {
        return governmentId != null && governmentId.equalsIgnoreCase("fascist")
                ? Math.max(0, fascistDays) : Math.max(0, standardDays);
    }

    /**
     * Exclusivity flag 3: full temple sovereignty synergies are the
     * Theocracy's. A Fascist state church runs at HALF — the temple
     * is a ministry office, not a seat of power. Other state faiths
     * sit between (config-tunable at runtime).
     */
    public static double stateFaithSynergyFactor(String governmentId) {
        if (governmentId == null) return 0.8;
        return switch (governmentId.toLowerCase()) {
            case "theocracy" -> 1.0;
            case "fascist" -> 0.5;
            default -> 0.8;
        };
    }

    /** Holy war authority lives with the faith only in a Theocracy; a Fascist state faith can never declare one on its own. */
    public static HolyWarAuthority holyWarAuthority(String governmentId, boolean hasStateFaith) {
        if (!hasStateFaith) return HolyWarAuthority.NONE;
        return freeFoundingExclusive(governmentId) ? HolyWarAuthority.FAITH : HolyWarAuthority.STATE_ONLY;
    }

    // ---------- Cult of the State (Fascist unique path) ----------

    /** Only a Fascist state may elevate ITSELF as the state cult: tenets fixed [Leader, Nation], unavailable to normal founding. */
    public static boolean canFormStateCult(String governmentId) {
        return governmentId != null && governmentId.equalsIgnoreCase("fascist");
    }

    /**
     * The cult dies with the regime: a government change away from
     * Fascist (or a successful coup against the regime) collapses it
     * to a historical record instantly.
     */
    public static boolean cultCollapses(boolean cultActive, String fromGovernment, String toGovernment, boolean coupSucceeded) {
        if (!cultActive) return false;
        if (coupSucceeded) return true;
        return fromGovernment != null && fromGovernment.equalsIgnoreCase("fascist")
                && (toGovernment == null || !toGovernment.equalsIgnoreCase("fascist"));
    }

    /** Every real religion counts the cult as heresy: Theocracies get a cheaper holy-war justification against a cult-state. */
    public static double holyWarCostFactorVsCultState(String attackerGovernmentId) {
        return freeFoundingExclusive(attackerGovernmentId) ? 0.5 : 0.75;
    }
}
