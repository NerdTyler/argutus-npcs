package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Government building styles + bills of materials (SPEC §19).
 * A style is data: layout pattern, primary material, road material and
 * width, and the government's signature building template. Every bill
 * is REAL materials drawn from faction/company storage — the planner
 * spawns nothing; a shortfall becomes a buy contract (§16/§18).
 * Anarchist style is deliberately empty: no planner, no signature.
 */
public final class BuildMaterials {
    private BuildMaterials() {}

    public record Style(String layout, String primaryMaterial, String roadMaterial,
                        int roadWidth, String signatureTemplate) {}

    public static Style styleFor(String governmentId) {
        if (governmentId == null) return styleFor("republic");
        return switch (governmentId.toLowerCase()) {
            case "fascist" -> new Style("GRID", "STONE_BRICKS", "POLISHED_DEEPSLATE", 3, "MONUMENT");
            case "monarchy" -> new Style("RADIAL", "STONE_BRICKS", "COBBLESTONE", 2, "KEEP");
            case "republic" -> new Style("CIVIC_BLOCKS", "BRICKS", "STONE_BRICKS", 2, "COURTHOUSE");
            case "theocracy" -> new Style("CONCENTRIC", "SANDSTONE", "SANDSTONE", 2, "TEMPLE");
            case "collective" -> new Style("COMMUNAL", "OAK_LOG", "DIRT_PATH", 2, "GRANARY");
            case "oligarchy" -> new Style("COMMERCIAL_DENSE", "BRICKS", "POLISHED_DIORITE", 3, "MARKET_HALL");
            case "anarchist" -> new Style("ORGANIC", "OAK_LOG", "DIRT_PATH", 1, null);
            case "warband" -> new Style("CAMP", "OAK_LOG", "DIRT_PATH", 1, "ARENA");
            case "junta" -> new Style("FORTIFIED_GRID", "STONE", "STONE", 3, "BARRACKS");
            case "feudal" -> new Style("FIEF_CLUSTERS", "COBBLESTONE", "COBBLESTONE", 2, "MANOR");
            case "technocracy" -> new Style("MODULAR", "SMOOTH_STONE", "SMOOTH_STONE", 2, "INFRASTRUCTURE_HUB");
            default -> new Style("CIVIC_BLOCKS", "BRICKS", "STONE_BRICKS", 2, "COURTHOUSE");
        };
    }

    /** Base bill per template, expressed in primary-material units + fixed extras. */
    private static Map<String, Integer> baseBill(String template) {
        return switch (template) {
            case "CITIZEN_HOUSE" -> Map.of("PRIMARY", 40, "OAK_LOG", 20, "GLASS", 4, "RED_BED", 1);
            case "BAKERY", "TACKLE_SHOP", "LUMBER_YARD" -> Map.of("PRIMARY", 55, "OAK_LOG", 25, "GLASS", 6);
            case "SMITHY" -> Map.of("PRIMARY", 60, "OAK_LOG", 20, "IRON_INGOT", 8, "GLASS", 4);
            case "GUARD_POST" -> Map.of("PRIMARY", 45, "OAK_LOG", 15);
            case "WAREHOUSE" -> Map.of("PRIMARY", 80, "OAK_LOG", 40, "CHEST", 12);
            // §66 (1.5.24): the healing station (a ward hall — glass for light, wool for bedding)
            // and the tavern (barrels + a brewing stand are the working stock of the house).
            case "HOSPITAL" -> Map.of("PRIMARY", 90, "OAK_LOG", 35, "GLASS", 10, "RED_BED", 4);
            // §68 (1.5.34): the apartment block (dense housing — 181 items for 6 beds
            // since §75 swapped WOOL 12 for 4 real beds) and the ruler's seat
            // (213 items — deliberately at signature scale, just above TOWN_HALL's 210).
            case "APARTMENT_BLOCK" -> Map.of("PRIMARY", 120, "OAK_LOG", 45, "GLASS", 12, "RED_BED", 4);
            case "RULERS_SEAT" -> Map.of("PRIMARY", 150, "OAK_LOG", 45, "GLASS", 16, "RED_BED", 2);
            case "TAVERN" -> Map.of("PRIMARY", 55, "OAK_LOG", 30, "GLASS", 6, "BARREL", 4, "BREWING_STAND", 1);
            // §69 (1.5.34): the HOTEL — 241 items since §75 (6 real beds for WOOL 16), the largest commercial build
            // short of a §30 Great Project (TOWN_HALL 210, seat 219, MARKET_HALL 166).
            case "HOTEL" -> Map.of("PRIMARY", 160, "OAK_LOG", 55, "GLASS", 20, "RED_BED", 6);
            case "MARKET_STALL" -> Map.of("PRIMARY", 10, "OAK_LOG", 18, "WHITE_WOOL", 2, "RED_WOOL", 2);
            // §76 (1.5.39): the FARM plot — dirt for the base + soil (123),
            // the fence ring (32), and one water bucket per channel cell (7;
            // the engine's bucket seam turns stock buckets into placed water).
            case "FARM" -> Map.of("DIRT", 123, "OAK_FENCE", 32, "WATER_BUCKET", 7);
            case "MARKET_HALL" -> Map.of("PRIMARY", 110, "OAK_LOG", 40, "GLASS", 16);
            case "TOWN_HALL" -> Map.of("PRIMARY", 140, "OAK_LOG", 50, "GLASS", 20);
            case "BARN" -> Map.of("PRIMARY", 30, "OAK_LOG", 50, "HAY_BLOCK", 10);
            case "WORKSHOP" -> Map.of("PRIMARY", 70, "OAK_LOG", 30, "IRON_INGOT", 6);
            case "WATCHTOWER" -> Map.of("PRIMARY", 65, "OAK_LOG", 20);
            case "LIBRARY" -> Map.of("PRIMARY", 70, "OAK_LOG", 35, "BOOKSHELF", 12, "GLASS", 10);
            // Signature buildings are landmarks: the biggest bills in the table.
            case "MONUMENT", "KEEP", "COURTHOUSE", "TEMPLE", "GRANARY", "ARENA", "BARRACKS", "MANOR", "INFRASTRUCTURE_HUB" ->
                    Map.of("PRIMARY", 160, "OAK_LOG", 40, "GLASS", 12);
            // §75 (1.5.38): HUT shares the CITIZEN_HOUSE layout (one real
            // bed) but keeps the default bill's scale — the bed is named
            // explicitly so the hut's bill carries its RED_BED.
            case "HUT" -> Map.of("PRIMARY", 50, "OAK_LOG", 20, "RED_BED", 1);
            default -> Map.of("PRIMARY", 50, "OAK_LOG", 20);
        };
    }

    /** Full bill for a template under a government: PRIMARY resolves to the style's primary material. */
    public static Map<String, Integer> bill(String template, String governmentId) {
        Style style = styleFor(governmentId);
        Map<String, Integer> out = new LinkedHashMap<>();
        baseBill(template).forEach((mat, qty) -> {
            String key = mat.equals("PRIMARY") ? style.primaryMaterial() : mat;
            out.merge(key, qty, Integer::sum);
        });
        return out;
    }

    public static int totalBlocks(Map<String, Integer> bill) {
        return bill.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** What of a bill the storage cannot cover — this shortfall is what a buy contract gets posted for. */
    public static Map<String, Integer> shortfall(Map<String, Integer> bill, Map<String, Integer> storageTotals) {
        Map<String, Integer> out = new LinkedHashMap<>();
        bill.forEach((mat, qty) -> {
            int have = storageTotals == null ? 0 : storageTotals.getOrDefault(mat, 0);
            if (have < qty) out.put(mat, qty - have);
        });
        return out;
    }
}
