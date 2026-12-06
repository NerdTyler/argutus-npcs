package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Building template layouts (SPEC §19). Pure logic: returns relative
 * block placements "dx,dy,dz,MATERIAL" for a template under a
 * government style. The build engine places these one by one from real
 * storage materials, only into air/replaceable blocks, never replacing
 * anything already there. Doorways are left as open gaps (no door
 * blocks) so NPC pathing never fights a door.
 */
public final class Templates {
    private Templates() {}

    /** Footprint {width, depth, wallHeight} per template family. */
    public static int[] footprint(String template) {
        return switch (template) {
            case "CITIZEN_HOUSE" -> new int[]{5, 5, 3};
            case "HUT" -> new int[]{4, 4, 2};
            case "MARKET_STALL" -> new int[]{3, 3, 2};
            case "WATCHTOWER" -> new int[]{3, 3, 6};
            case "WAREHOUSE" -> new int[]{7, 7, 4};
            // §66 (1.5.24): HOSPITAL — a ward hall on the town-hall footprint;
            // TAVERN — a broad low hall, one step up from a shop.
            case "HOSPITAL" -> new int[]{9, 7, 4};
            // §69 (1.5.34): HOTEL — the town's grand commercial house, 13×9×5.
            case "HOTEL" -> new int[]{13, 9, 5};
            case "TAVERN" -> new int[]{7, 5, 3};
            // §68 (1.5.34): APARTMENT_BLOCK — an 11×9 two-storey shell, wall
            // height 5 (≈390 layout blocks, 6 units); RULERS_SEAT — the
            // TOWN_HALL/HOSPITAL 9×7×4 shell (≈245 blocks, 1 reserved unit).
            case "APARTMENT_BLOCK" -> new int[]{11, 9, 5};
            case "RULERS_SEAT" -> new int[]{9, 7, 4};
            case "TOWN_HALL", "MARKET_HALL", "PORT" -> new int[]{9, 7, 4};
            // v1.1 catalog (Tyler 2026-11-27): SCHOOL (education), SHRINE/CATHEDRAL
            // (churches — TEMPLE already above; Faith registers holy-site tiers),
            // PRISON (Justice facility blueprint; JAIL above serves small holding).
            case "SCHOOL" -> new int[]{11, 7, 5};
            case "SHRINE" -> new int[]{5, 5, 4};
            case "CATHEDRAL" -> new int[]{17, 13, 10};
            case "PRISON" -> new int[]{13, 9, 6};
            case "EMBASSY" -> new int[]{9, 7, 4};
            case "JAIL", "STATION" -> new int[]{7, 7, 4};
            case "LIGHTHOUSE" -> new int[]{3, 3, 9};
            case "MONUMENT", "KEEP", "COURTHOUSE", "TEMPLE", "GRANARY", "ARENA", "BARRACKS", "MANOR", "INFRASTRUCTURE_HUB" ->
                    new int[]{7, 7, 5};
            // §80 (1.5.39): the industry sites + the corporate office.
            // FACTORY_FARM is an open-air complex (fields + pens, bespoke
            // layout below); MATERIALS_YARD an open yard; the rest are
            // working halls on the shop/hall shells with trade flavour.
            case "FACTORY_FARM" -> new int[]{15, 13, 3};
            case "MATERIALS_YARD" -> new int[]{11, 9, 2};
            case "MINE_WORKS" -> new int[]{7, 7, 5};
            case "CANNERY", "SAWMILL", "GAME_HALL", "CORPORATE_OFFICE" -> new int[]{9, 7, 4};
            default -> new int[]{6, 6, 3}; // shops and workshops
        };
    }

    public static List<String> layout(String template, String governmentId) {
        BuildMaterials.Style style = BuildMaterials.styleFor(governmentId);
        String primary = style.primaryMaterial();
        int[] fp = footprint(template);
        int w = fp[0], d = fp[1], h = fp[2];
        // §80 (1.5.39): the two open-air sites generate bespoke layouts -
        // a factory farm is fields and pens, not a walled shell, and a
        // materials yard is a fenced yard with bays, not a hall.
        if (template.equals("FACTORY_FARM")) return factoryFarm(w, d, primary);
        if (template.equals("MATERIALS_YARD")) return materialsYard(w, d, primary);
        List<String> out = new ArrayList<>();
        boolean stall = template.equals("MARKET_STALL");
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                out.add(x + ",0," + z + "," + primary); // floor
                boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                if (!edge) continue;
                boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1);
                boolean doorGap = z == d - 1 && x == w / 2;
                for (int y = 1; y <= h; y++) {
                    if (doorGap && y <= 2) continue;
                    if (stall && !corner && y > 1) continue; // open-air stall: posts + roof only
                    String mat = corner ? "OAK_LOG" : primary;
                    if (!corner && y == h && (x + z) % 3 == 0) mat = "GLASS"; // window band
                    out.add(x + "," + y + "," + z + "," + mat);
                }
            }
        }
        // Roof: full slab of planks at h+1.
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                out.add(x + "," + (h + 1) + "," + z + ",OAK_PLANKS");
            }
        }
        // Interior flavour by family: carpet in houses, counter in shops, torch pillar in halls.
        if (template.equals("CITIZEN_HOUSE") || template.equals("HUT")) {
            out.add("1,1,1,RED_WOOL");
            out.add("2,1,1,WHITE_WOOL");
        } else if (!stall && !template.equals("WATCHTOWER")) {
            for (int x = 1; x < w - 1; x++) out.add(x + ",1,1,OAK_PLANKS"); // counter / bench row
        }
        if (template.equals("WATCHTOWER")) {
            out.add("1," + (h + 2) + ",1,TORCH");
        }
        // §66 (1.5.24): the ward's bed pairs (the white/red wool reads as bedding,
        // the same convention as the citizen houses) and the tavern's working
        // heart — barrels and a brewing stand behind the counter row.
        if (template.equals("HOSPITAL")) {
            out.add("1,1,3,WHITE_WOOL"); out.add("2,1,3,RED_WOOL");
            out.add("1,1,5,WHITE_WOOL"); out.add("2,1,5,RED_WOOL");
            out.add((w - 3) + ",1,3,WHITE_WOOL"); out.add((w - 2) + ",1,3,RED_WOOL");
            out.add((w - 3) + ",1,5,WHITE_WOOL"); out.add((w - 2) + ",1,5,RED_WOOL");
        }
        // §68 (1.5.34): the apartment's bed pairs (the house/ward wool
        // convention, three pairs for six units) and the seat's residence
        // wing — a bed pair beside the counter row that reads as the
        // office's desk front (S3: the office is part of the floor plan).
        if (template.equals("APARTMENT_BLOCK")) {
            out.add("1,1,3,WHITE_WOOL"); out.add("2,1,3,RED_WOOL");
            out.add("1,1,5,WHITE_WOOL"); out.add("2,1,5,RED_WOOL");
            out.add((w - 3) + ",1,3,WHITE_WOOL"); out.add((w - 2) + ",1,3,RED_WOOL");
            out.add((w - 3) + ",1,5,WHITE_WOOL"); out.add((w - 2) + ",1,5,RED_WOOL");
        }
        if (template.equals("RULERS_SEAT")) {
            out.add("1,1,3,WHITE_WOOL"); out.add("2,1,3,RED_WOOL");
            out.add("1,1,5,WHITE_WOOL"); out.add("2,1,5,RED_WOOL");
        }
        // §69 (1.5.34): the hotel's guest-room bed pairs — four pairs for
        // eight guest rooms, the house/ward wool convention at hotel scale.
        if (template.equals("HOTEL")) {
            out.add("1,1,3,WHITE_WOOL"); out.add("2,1,3,RED_WOOL");
            out.add("1,1,5,WHITE_WOOL"); out.add("2,1,5,RED_WOOL");
            out.add("1,1,7,WHITE_WOOL"); out.add("2,1,7,RED_WOOL");
            out.add((w - 3) + ",1,3,WHITE_WOOL"); out.add((w - 2) + ",1,3,RED_WOOL");
            out.add((w - 3) + ",1,5,WHITE_WOOL"); out.add((w - 2) + ",1,5,RED_WOOL");
            out.add((w - 3) + ",1,7,WHITE_WOOL"); out.add((w - 2) + ",1,7,RED_WOOL");
        }
        if (template.equals("TAVERN")) {
            out.add("1,1," + (d - 2) + ",BARREL");
            out.add((w - 2) + ",1," + (d - 2) + ",BARREL");
            out.add((w / 2) + ",1," + (d - 2) + ",BREWING_STAND");
        }
        // §80 (1.5.39): the industry halls' working flavour - each site
        // reads as its trade, on top of the shared shell + counter row.
        if (template.equals("MINE_WORKS")) {
            // The headframe: two log legs over the roof centre, a crossbeam
            // and an iron pulley block; rails run the floor to the door and
            // a furnace pair works the back wall.
            for (int y = h + 2; y <= h + 3; y++) {
                out.add((w / 2 - 1) + "," + y + "," + (d / 2) + ",OAK_LOG");
                out.add((w / 2 + 1) + "," + y + "," + (d / 2) + ",OAK_LOG");
            }
            for (int x = w / 2 - 1; x <= w / 2 + 1; x++) out.add(x + "," + (h + 4) + "," + (d / 2) + ",OAK_LOG");
            out.add((w / 2) + "," + (h + 3) + "," + (d / 2) + ",IRON_BLOCK");
            for (int z = 2; z <= d - 2; z++) out.add((w / 2) + ",1," + z + ",RAIL");
            out.add("1,1," + (d - 2) + ",FURNACE");
            out.add((w - 2) + ",1," + (d - 2) + ",FURNACE");
        }
        if (template.equals("CANNERY")) {
            // Drying racks: two fence rails on posts across the hall, and
            // the barrel row the catch is packed into.
            for (int z : new int[]{2, 4}) {
                for (int x = 2; x <= w - 3; x++) {
                    out.add(x + ",1," + z + ",OAK_FENCE");
                    out.add(x + ",2," + z + ",OAK_FENCE");
                }
            }
            for (int x = 1; x <= w - 2; x += 2) out.add(x + ",1," + (d - 2) + ",BARREL");
        }
        if (template.equals("SAWMILL")) {
            // The log yard stands inside: two-high log piles, and the
            // stonecutter that reads as the saw bench.
            for (int x : new int[]{2, 3}) {
                for (int z : new int[]{4, 5}) {
                    out.add(x + ",1," + z + ",OAK_LOG");
                    out.add(x + ",2," + z + ",OAK_LOG");
                }
            }
            out.add((w / 2) + ",1,3,STONECUTTER");
            out.add((w - 2) + ",1," + (d - 2) + ",BARREL");
        }
        if (template.equals("GAME_HALL")) {
            // Smoking fires at the back corners under the rack row.
            out.add("1,1," + (d - 2) + ",CAMPFIRE");
            out.add((w - 2) + ",1," + (d - 2) + ",CAMPFIRE");
            for (int x = 2; x <= w - 3; x++) out.add(x + ",2,2,OAK_FENCE");
        }
        if (template.equals("CORPORATE_OFFICE")) {
            // The office's furniture: a lectern desk at the centre, the
            // charter shelves, and the office vault chest.
            out.add((w / 2) + ",1,2,LECTERN");
            out.add("1,1,3,BOOKSHELF");
            out.add("1,1,4,BOOKSHELF");
            out.add((w - 2) + ",1," + (d - 2) + ",CHEST");
        }
        return out;
    }

    public static int blockCount(String template, String governmentId) {
        return layout(template, governmentId).size();
    }

    /**
     * §80 (1.5.39): FACTORY_FARM - an industrial farm, not a cottage
     * garden: a fenced 15x13 complex; crop rows (dirt + wheat) split by
     * gravel irrigation channels in the front two-thirds, and an animal
     * pen in the back third with a hay stack and a roofed shelter bay.
     */
    private static List<String> factoryFarm(int w, int d, String primary) {
        List<String> out = new ArrayList<>();
        int penZ = d - 5; // first row of the pen complex
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                out.add(x + ",0," + z + ",DIRT"); // the worked ground
                boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                if (edge) {
                    boolean gate = z == d - 1 && x == w / 2;
                    out.add(x + ",1," + z + "," + (gate ? "OAK_FENCE_GATE" : "OAK_FENCE"));
                    continue;
                }
                if (z >= penZ) continue; // pen ground stays bare dirt
                // Crop field: every third row is a gravel channel; the
                // rows between carry the crop.
                if (z % 3 == 0) out.add(x + ",1," + z + ",GRAVEL");
                else out.add(x + ",1," + z + ",WHEAT");
            }
        }
        // The pen's inner fence (front side + a gate), hay, and shelter.
        for (int x = 1; x < w - 1; x++) {
            boolean gate = x == w / 2;
            out.add(x + ",1," + penZ + "," + (gate ? "OAK_FENCE_GATE" : "OAK_FENCE"));
        }
        out.add("2,1," + (d - 3) + ",HAY_BLOCK");
        out.add("2,2," + (d - 3) + ",HAY_BLOCK");
        for (int x = w - 4; x <= w - 2; x++) {
            for (int z = d - 4; z <= d - 2; z++) {
                out.add(x + ",3," + z + ",OAK_PLANKS"); // shelter roof
            }
        }
        for (int x : new int[]{w - 4, w - 2}) {
            for (int z : new int[]{d - 4, d - 2}) {
                out.add(x + ",1," + z + "," + primary);
                out.add(x + ",2," + z + "," + primary);
            }
        }
        return out;
    }

    /**
     * §80 (1.5.39): MATERIALS_YARD - a graded gravel yard inside a fence:
     * chest/barrel storage bays along the back and an open-fronted
     * shelter shed in the corner. No walls - the stock is the building.
     */
    private static List<String> materialsYard(int w, int d, String primary) {
        List<String> out = new ArrayList<>();
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                out.add(x + ",0," + z + ",GRAVEL");
                boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                if (edge) {
                    boolean gate = z == d - 1 && x == w / 2;
                    out.add(x + ",1," + z + "," + (gate ? "OAK_FENCE_GATE" : "OAK_FENCE"));
                }
            }
        }
        // Storage bays along the back: chest pairs with a barrel between.
        for (int x = 1; x <= w - 2; x++) {
            if (x % 3 == 0) out.add(x + ",1,1,BARREL");
            else out.add(x + ",1,1,CHEST");
        }
        // The shelter shed: four posts and a plank roof, open at the front.
        for (int x : new int[]{1, 3}) {
            for (int z : new int[]{d - 4, d - 2}) {
                out.add(x + ",1," + z + ",OAK_LOG");
                out.add(x + ",2," + z + ",OAK_LOG");
            }
        }
        for (int x = 1; x <= 3; x++) {
            for (int z = d - 4; z <= d - 2; z++) out.add(x + ",3," + z + ",OAK_PLANKS");
        }
        out.add("2,1," + (d - 3) + "," + primary);
        return out;
    }
}
