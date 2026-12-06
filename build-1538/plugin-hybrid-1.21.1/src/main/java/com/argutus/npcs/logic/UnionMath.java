package com.argutus.npcs.logic;

/**
 * Personal unions (Tyler 2026-11-27, SPEC §28.13 + Crown SPEC
 * §C11). DATA + trigger math ship in this wave; union LIFE and
 * the United Kingdom integration decision are Crown-line runtime
 * ("in the future" — Tyler's words). A union forms when ONE
 * person stands FIRST in the active lines of two factions at
 * once: two kingdoms, one crown — the junior partner becomes a
 * subject of the senior under Crown's subjects system, keeping
 * its own government, constitution, Director, and citizens.
 */
public final class UnionMath {

    private UnionMath() {}

    /** The trigger: the same person heads both active lines. */
    public static boolean unionTrigger(String firstOfLineA, String firstOfLineB) {
        return firstOfLineA != null && firstOfLineA.equals(firstOfLineB);
    }

    /** The junior partner is the smaller faction (fewer claims); ties break to the later-succeeding line (B). */
    public static String juniorPartner(String factionA, int claimsA, String factionB, int claimsB) {
        if (claimsA == claimsB) return factionB;
        return claimsA < claimsB ? factionA : factionB;
    }

    /** Unions are per-generation: each new succession in EITHER partner re-tests the union. A different heir ends it cleanly. */
    public static boolean unionSurvivesSuccession(String unionHeadId, String newFirstOfLine) {
        return unionHeadId != null && unionHeadId.equals(newFirstOfLine);
    }

    /** Integration (United Kingdom) unlock: union held a full generation at high legitimacy in BOTH partners. */
    public static boolean integrationUnlocked(int generationsHeld, double legitimacySenior, double legitimacyJunior,
                                              double legitimacyFloor) {
        return generationsHeld >= 1 && legitimacySenior >= legitimacyFloor && legitimacyJunior >= legitimacyFloor;
    }
}
