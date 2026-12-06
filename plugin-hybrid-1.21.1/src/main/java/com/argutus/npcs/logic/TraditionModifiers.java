package com.argutus.npcs.logic;

import java.util.Collection;

/**
 * The tradition layer of the NPCs ModifierStack pipeline (Factions
 * SPEC traditions addendum, channel 2; audit E-2 wiring): slotted
 * between doctrine and company in {@code NpcManager.modifiersFor}.
 * Only the addendum's NPC-channel effects live here — every value is
 * a config-fed DESIGN DEFAULT from the addendum, never invented:
 *   Bountiful Harvest — citizen food draw ×0.9 (ModifierStack food
 *     term); plague outbreak roll modifier −25% (health & plague
 *     pass propensity term).
 *   Hall of the Dead — citizen strike-speed ×0.9 (ModifierStack
 *     strike term, still inside the [0.25, 2.0] clamp); veteran
 *     training aura strength +25% (the aura percent in modifiersFor).
 *   Archivists — citizen education leveling speed +15% (the daily
 *     schooling gain in NpcManager.schoolingDaily).
 * Tradition ids are Factions' TraditionMath ids (lowercase snake).
 */
public final class TraditionModifiers {
    private TraditionModifiers() {}

    public static final String BOUNTIFUL_HARVEST = "bountiful_harvest";
    public static final String ARCHIVISTS = "archivists";
    public static final String HALL_OF_THE_DEAD = "hall_of_the_dead";

    public static boolean holds(Collection<String> traditionIds, String id) {
        if (traditionIds == null || id == null) return false;
        for (String t : traditionIds) if (t != null && t.equalsIgnoreCase(id)) return true;
        return false;
    }

    /**
     * The ModifierStack layer for a faction's held traditions:
     * food-draw and strike-speed multipliers; every other term neutral.
     * Returns a neutral layer when the faction holds neither
     * pipeline tradition, so insertion is always safe.
     */
    public static Modifiers layerFor(Collection<String> traditionIds, double bountifulFoodMult, double hallStrikeMult) {
        double food = holds(traditionIds, BOUNTIFUL_HARVEST) ? bountifulFoodMult : 1.0;
        double strike = holds(traditionIds, HALL_OF_THE_DEAD) ? hallStrikeMult : 1.0;
        if (food == 1.0 && strike == 1.0) return Modifiers.neutral();
        return new Modifiers(1.0, 1.0, food, 1.0, strike, 1.0, 1.0, 0, true, false, java.util.Set.of(), 1.0);
    }

    /** Archivists: multiplier on the daily education gain (addendum: +15% leveling speed). */
    public static double educationGainMult(Collection<String> traditionIds, double archivistsMult) {
        return holds(traditionIds, ARCHIVISTS) ? archivistsMult : 1.0;
    }

    /** Hall of the Dead: multiplier on the veteran training-aura strength (addendum: +25%). */
    public static double veteranAuraMult(Collection<String> traditionIds, double hallAuraMult) {
        return holds(traditionIds, HALL_OF_THE_DEAD) ? hallAuraMult : 1.0;
    }

    /** Bountiful Harvest: multiplier on the plague outbreak propensity (addendum: −25% roll modifier). */
    public static double plaguePropensityMult(Collection<String> traditionIds, double bountifulMult) {
        return holds(traditionIds, BOUNTIFUL_HARVEST) ? bountifulMult : 1.0;
    }
}
