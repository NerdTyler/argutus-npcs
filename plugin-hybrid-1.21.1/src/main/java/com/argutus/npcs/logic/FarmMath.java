package com.argutus.npcs.logic;

/**
 * §76 (NPCs 1.5.39) — FACTION FARMS. Pure half: the farm plot's
 * geometry, its crop rows, the seed table, the Director's want
 * predicate, and the siting rule.
 *
 * Tyler's order (2026-12-01 13:21 EST): "let the npcs in my
 * faction farm on my land until i say otherwise." Farming on
 * faction land is a NAMED, REVOCABLE switch on the faction's
 * Director record (DirectorEntry.farm), default OFF for every
 * faction; while it is off, nothing in this section runs and
 * behaviour is exactly the shipped 1.5.38 behaviour.
 *
 * THE PLOT (Templates FARM, 9×9): a dirt base, a fence ring, one
 * water channel row (dz=4) and 42 soil cells. The recorded layout
 * carries NO farmland and NO crops — deliberately: §60 maintains
 * the recorded map, and a harvested crop must never read as
 * damage. Upkeep (the shell) tills soil cells to FARMLAND (the
 * recorded DIRT then reads "altered" — hands off, never billed)
 * and plants the row's crop from SEED STOCK IN THE STORES.
 */
public final class FarmMath {

    private FarmMath() {}

    public static final String TEMPLATE = "FARM";

    /** Plot width/depth (Templates.footprint FARM). Interior cells run 1..7 on both axes. */
    public static final int SIZE = 9;
    /** The water channel row (dz, relative to the plot origin). */
    public static final int WATER_ROW = 4;

    /** A cell inside the fence ring. */
    public static boolean interior(int dx, int dz) {
        return dx >= 1 && dx < SIZE - 1 && dz >= 1 && dz < SIZE - 1;
    }

    /** The channel row: water, never soil, never planted. */
    public static boolean waterCell(int dx, int dz) {
        return interior(dx, dz) && dz == WATER_ROW;
    }

    /** A soil cell: interior, off the channel — tilled and planted by upkeep. */
    public static boolean soilCell(int dx, int dz) {
        return interior(dx, dz) && dz != WATER_ROW;
    }

    /** Soil cells per plot: 7×7 interior − the 7 channel cells = 42. */
    public static int soilCellCount() {
        int n = 0;
        for (int dx = 0; dx < SIZE; dx++) for (int dz = 0; dz < SIZE; dz++) if (soilCell(dx, dz)) n++;
        return n;
    }

    /**
     * The crop a soil cell grows — the plot's row plan (the same
     * crop replants after every harvest, so the plot keeps its
     * shape): wheat rows flank the channel's north side, carrots
     * beside it, potatoes and carrots south, wheat at the far row.
     */
    public static String cropForCell(int dx, int dz) {
        if (!soilCell(dx, dz)) return null;
        return switch (dz) {
            case 1, 2, 7 -> "WHEAT";
            case 3, 6 -> "CARROTS";
            case 5 -> "POTATOES";
            default -> null;
        };
    }

    /** The seed-stock item one planting of a crop consumes — drawn from the town's stores, never conjured. */
    public static String seedForCrop(String crop) {
        if (crop == null) return null;
        return switch (crop) {
            case "WHEAT" -> "WHEAT_SEEDS";
            case "CARROTS" -> "CARROT";
            case "POTATOES" -> "POTATO";
            default -> null;
        };
    }

    /** A block that is tillable soil waiting for the hoe (upkeep tills it, then plants). */
    public static boolean tillable(String material) {
        return "DIRT".equals(material) || "GRASS_BLOCK".equals(material) || "COARSE_DIRT".equals(material);
    }

    /** A block state upkeep may plant into (the crop cell above a soil cell). */
    public static boolean plantable(String material) {
        return "AIR".equals(material) || "CAVE_AIR".equals(material);
    }

    /**
     * THE DIRECTOR'S FARM WANT: the switch is on, the town has at
     * least one farmer to work the plot, and no farm already
     * stands or is building for the town (one farm per town in
     * v1 — a town that wants a second plot designates it by hand).
     * Switch off ⇒ no want, ever: behaviour identical to 1.5.38.
     */
    public static boolean wantFarm(boolean switchOn, int farmersInTown, boolean farmStandingOrBuilding) {
        return switchOn && farmersInTown > 0 && !farmStandingOrBuilding;
    }

    /**
     * THE SITING RULE: a farm is sited only on the faction's OWN
     * claimed land — the Director checks the plot origin's claim
     * before starting, and §70.4's held class (a cell outside the
     * faction's own claims pends, never builds) guards every cell
     * after that. A farm is NEVER sited outside the claims.
     */
    public static boolean siteCellAllowed(boolean inOwnClaim) {
        return inOwnClaim;
    }
}
