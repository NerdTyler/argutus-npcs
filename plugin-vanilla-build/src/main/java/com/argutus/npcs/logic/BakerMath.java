package com.argutus.npcs.logic;

import java.util.List;

/**
 * The baker (SPEC §40, NPCs 1.5.5 — Tyler's orders 2026-11-28
 * 19:07-19:09 EST: "add a baker so a town can be completely self
 * sustaining — and faction" + "have him have the option of finding
 * the wheat automatically"). Pure logic: the conversion ratio, the
 * away-work daily cap, and the wheat search plan. The runtime
 * (NpcManager) maps the plan's slots to real chest inventories.
 *
 * THE HONESTY RULE: the baker CONVERTS, he never creates. Bread
 * out never exceeds wheat in / 3 — the true vanilla crafting ratio
 * (3 wheat -> 1 bread, no fuel, no smelting in v1: smelted foods
 * would need a fuel rule this design refuses to conjure away).
 */
public final class BakerMath {
    private BakerMath() {}

    /** Wheat consumed per loaf — the vanilla crafting recipe, verbatim. */
    public static final int WHEAT_PER_BREAD = 3;

    /**
     * One storage slot in the wheat search plan. The runtime maps
     * each to a chest inventory (or nothing, when undesignated):
     * PERSONAL = the baker's assigned chest; MATERIAL / FOOD = his
     * owner's designated stores; TOWN_MATERIAL / TOWN_FOOD = his
     * §36 town's own stores, when they differ from the owner's;
     * MATERIAL_FALLBACK = the material store, consulted ONLY when
     * no personal chest resolves (the OFF plan's documented
     * fallback — an unassigned baker still has a town bin).
     */
    public enum Slot { PERSONAL, MATERIAL, FOOD, TOWN_MATERIAL, TOWN_FOOD, MATERIAL_FALLBACK }

    /**
     * The search plan for one baker. Auto-find ON (Tyler's option,
     * default): the whole town storage, in order — personal chest,
     * material, food, then the town's own stores. OFF: his assigned
     * chest only, with the material fallback when he has none.
     * Wheat is withdrawn strictly in plan order.
     */
    public static List<Slot> searchOrder(boolean autoFind) {
        if (autoFind) return List.of(Slot.PERSONAL, Slot.MATERIAL, Slot.FOOD, Slot.TOWN_MATERIAL, Slot.TOWN_FOOD);
        return List.of(Slot.PERSONAL, Slot.MATERIAL_FALLBACK);
    }

    /** Loaves a wheat stock bakes: floor(wheat / 3); negative stock bakes nothing. */
    public static int breadFromWheat(int wheat) {
        if (wheat <= 0) return 0;
        return wheat / WHEAT_PER_BREAD;
    }

    /**
     * How many loaves one baker converts in a simulated day:
     * min(what the wheat allows, the daily cap, what the food
     * chest can hold). All inputs floor at 0.
     */
    public static int conversions(int wheatAvailable, int dailyCap, int fittableBread) {
        int n = Math.min(breadFromWheat(wheatAvailable), Math.max(0, dailyCap));
        return Math.min(n, Math.max(0, fittableBread));
    }

    /**
     * The away-work daily cap: round-half-up of base x efficiency
     * x level multiplier (the §37 yield rounding, minus the trait
     * term — the brief pins base x efficiency x level). Efficiency
     * clamps to [0,1], multipliers floor at 0, a non-positive base
     * disables the simulated bake.
     */
    public static int dailyCap(int basePerDay, double efficiency, double levelMult) {
        if (basePerDay <= 0) return 0;
        double eff = Math.max(0.0, Math.min(1.0, efficiency));
        return (int) Math.round(basePerDay * eff * Math.max(0.0, levelMult));
    }
}
