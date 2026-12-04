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
            // §76 (1.5.39): FARM — a 9×9 worked plot (fence ring, water
            // channel, 42 soil cells); height is nominal (no walls/roof).
            case "FARM" -> new int[]{9, 9, 1};
            case "SCHOOL" -> new int[]{11, 7, 5};
            case "SHRINE" -> new int[]{5, 5, 4};
            case "CATHEDRAL" -> new int[]{17, 13, 10};
            case "PRISON" -> new int[]{13, 9, 6};
            case "EMBASSY" -> new int[]{9, 7, 4};
            case "JAIL", "STATION" -> new int[]{7, 7, 4};
            case "LIGHTHOUSE" -> new int[]{3, 3, 9};
            case "MONUMENT", "KEEP", "COURTHOUSE", "TEMPLE", "GRANARY", "ARENA", "BARRACKS", "MANOR", "INFRASTRUCTURE_HUB" ->
                    new int[]{7, 7, 5};
            default -> new int[]{6, 6, 3}; // shops and workshops
        };
    }

    public static List<String> layout(String template, String governmentId) {
        BuildMaterials.Style style = BuildMaterials.styleFor(governmentId);
        String primary = style.primaryMaterial();
        int[] fp = footprint(template);
        int w = fp[0], d = fp[1], h = fp[2];
        List<String> out = new ArrayList<>();
        // §76 (1.5.39): the FARM plot — dirt base, fence ring, water
        // channel, dirt soil. NO farmland and NO crops in the recorded
        // layout, ever: §60 maintains the recorded map, and a harvested
        // crop must never read as damage. FarmMath holds the geometry;
        // upkeep tills + plants from seed stock after completion.
        // The channel's WATER entries are placed by the engine's
        // bucket seam (one WATER_BUCKET of stock per cell, BuildEngine).
        if (template.equals("FARM")) {
            for (int x = 0; x < 9; x++) {
                for (int z = 0; z < 9; z++) {
                    out.add(x + ",0," + z + ",DIRT");
                    boolean edge = x == 0 || z == 0 || x == 8 || z == 8;
                    if (edge) out.add(x + ",1," + z + ",OAK_FENCE");
                    else if (z == FarmMath.WATER_ROW) out.add(x + ",1," + z + ",WATER");
                    else out.add(x + ",1," + z + ",DIRT");
                }
            }
            return out;
        }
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
            out.add("1,1,1,RED_BED");
            out.add("2,1,1,RED_BED");
        } else if (!stall && !template.equals("WATCHTOWER")) {
            for (int x = 1; x < w - 1; x++) out.add(x + ",1,1,OAK_PLANKS"); // counter / bench row
        }
        if (template.equals("WATCHTOWER")) {
            out.add("1," + (h + 2) + ",1,TORCH");
        }
        // §66 (1.5.24): the ward's beds and the tavern's working
        // heart — barrels and a brewing stand behind the counter row.
        if (template.equals("HOSPITAL")) {
            out.add("1,1,3,RED_BED"); out.add("2,1,3,RED_BED");
            out.add("1,1,5,RED_BED"); out.add("2,1,5,RED_BED");
            out.add((w - 3) + ",1,3,RED_BED"); out.add((w - 2) + ",1,3,RED_BED");
            out.add((w - 3) + ",1,5,RED_BED"); out.add((w - 2) + ",1,5,RED_BED");
        }
        // §68 (1.5.34): the apartment's beds (four pairs for six units)
        // and the seat's residence wing — a bed beside the counter row
        // (S3: the office is part of the floor plan).
        if (template.equals("APARTMENT_BLOCK")) {
            out.add("1,1,3,RED_BED"); out.add("2,1,3,RED_BED");
            out.add("1,1,5,RED_BED"); out.add("2,1,5,RED_BED");
            out.add((w - 3) + ",1,3,RED_BED"); out.add((w - 2) + ",1,3,RED_BED");
            out.add((w - 3) + ",1,5,RED_BED"); out.add((w - 2) + ",1,5,RED_BED");
        }
        if (template.equals("RULERS_SEAT")) {
            out.add("1,1,3,RED_BED"); out.add("2,1,3,RED_BED");
            out.add("1,1,5,RED_BED"); out.add("2,1,5,RED_BED");
        }
        // §69 (1.5.34): the hotel's guest-room beds — six pairs.
        // §75 (1.5.38): every registered bed above is TWO RED_BED entries
        // (one per cell of one real bed; BedMath holds the geometry).
        if (template.equals("HOTEL")) {
            out.add("1,1,3,RED_BED"); out.add("2,1,3,RED_BED");
            out.add("1,1,5,RED_BED"); out.add("2,1,5,RED_BED");
            out.add("1,1,7,RED_BED"); out.add("2,1,7,RED_BED");
            out.add((w - 3) + ",1,3,RED_BED"); out.add((w - 2) + ",1,3,RED_BED");
            out.add((w - 3) + ",1,5,RED_BED"); out.add((w - 2) + ",1,5,RED_BED");
            out.add((w - 3) + ",1,7,RED_BED"); out.add((w - 2) + ",1,7,RED_BED");
        }
        if (template.equals("TAVERN")) {
            out.add("1,1," + (d - 2) + ",BARREL");
            out.add((w - 2) + ",1," + (d - 2) + ",BARREL");
            out.add((w / 2) + ",1," + (d - 2) + ",BREWING_STAND");
        }
        return out;
    }

    public static int blockCount(String template, String governmentId) {
        return layout(template, governmentId).size();
    }
}
