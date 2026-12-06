package com.argutus.npcs.logic;

import java.util.*;

/**
 * Great Projects pure logic (SPEC §30.14) — no Bukkit types. Stage
 * sizing, per-stage bills with the Great Work multiplier (R7: 10x the
 * cathedral bill), tier-scaled concurrency (R20), the §30.6 workforce
 * priority rule, joint bill splits (R22), salvage/repair fractions,
 * ruin-adoption stage credit, and §30.11 road-speed eligibility
 * (member x completed x undamaged, ridden horse included — R26).
 * All numbers are the §30.12 DESIGN DEFAULTS, config-fed by callers.
 */
public final class ProjectMath {
    private ProjectMath() {}

    public enum Type {
        INTER_CLAIM_ROAD("Inter-Claim Road", 3),
        WALLS("Walls", 3),
        CATHEDRAL("Cathedral", 3),
        GRAND_HARBOR("Grand Harbor", 3),
        AQUEDUCT_GRANARY("Aqueduct & Granary", 2),
        FACTION_HALL("Faction Hall / Palace", 3),
        GREAT_WORK("The Great Work", 6);
        public final String display; public final int stages;
        Type(String d, int s) { display = d; stages = s; }
        public static Type parse(String s) {
            if (s == null) return null;
            String n = s.trim().toUpperCase().replace('-', '_').replace(' ', '_');
            for (Type t : values()) if (t.name().equals(n) || t.display.equalsIgnoreCase(s.trim())) return t;
            return switch (n) {
                case "ROAD", "HIGHWAY" -> INTER_CLAIM_ROAD;
                case "WALL", "PERIMETER" -> WALLS;
                case "HARBOR", "HARBOUR" -> GRAND_HARBOR;
                case "AQUEDUCT", "GRANARY" -> AQUEDUCT_GRANARY;
                case "HALL", "PALACE", "COMMONS" -> FACTION_HALL;
                case "GREATWORK", "THE_GREAT_WORK" -> GREAT_WORK;
                default -> null;
            };
        }
    }

    /** Anarchists raise no Cathedral or Palace (§30.2 flavor rule, structural). */
    public static boolean typeAvailableFor(Type t, String governmentId) {
        if (t == null) return false;
        if ("anarchist".equalsIgnoreCase(governmentId == null ? "" : governmentId))
            return t != Type.CATHEDRAL && t != Type.FACTION_HALL;
        return true;
    }

    /** Base per-stage bill (material -> qty) before style swaps / multipliers. */
    public static Map<String, Integer> baseStageBill(Type t, int stage) {
        Map<String, Integer> b = new LinkedHashMap<>();
        switch (t) {
            case INTER_CLAIM_ROAD -> { b.put("COBBLESTONE", 64); b.put("GRAVEL", 32); if (stage >= 2) { b.put("TORCH", 16); b.put("OAK_FENCE", 8); } }
            case WALLS -> { b.put("STONE_BRICKS", 96); b.put("COBBLESTONE", 32); if (stage >= 2) b.put("IRON_BARS", 12); }
            case CATHEDRAL -> { b.put("STONE_BRICKS", 128); b.put("GLASS", 32); b.put("OAK_PLANKS", 48); if (stage >= 2) { b.put("GOLD_INGOT", 4); b.put("CANDLE", 16); } }
            case GRAND_HARBOR -> { b.put("OAK_LOG", 64); b.put("STONE", 64); if (stage >= 1) b.put("IRON_INGOT", 8); if (stage >= 2) b.put("LANTERN", 12); }
            case AQUEDUCT_GRANARY -> { b.put("STONE", 80); b.put("OAK_PLANKS", 40); if (stage >= 1) b.put("WHEAT", 32); }
            case FACTION_HALL -> { b.put("STONE_BRICKS", 112); b.put("OAK_PLANKS", 64); if (stage >= 2) b.put("QUARTZ_BLOCK", 16); }
            case GREAT_WORK -> { /* derived from the cathedral bill x multiplier in stageBill */ }
        }
        return b;
    }

    /** Per-stage bill. GREAT_WORK = cathedral bill x multiplier (R7, default 10). Warband walls swap to timber-heavy (§30.2). */
    public static Map<String, Integer> stageBill(Type t, int stage, String governmentId, double greatWorkMultiplier) {
        if (t == Type.GREAT_WORK) {
            Map<String, Integer> out = new LinkedHashMap<>();
            baseStageBill(Type.CATHEDRAL, Math.min(stage, 2)).forEach((k, v) -> out.put(k, (int) Math.ceil(v * greatWorkMultiplier)));
            out.put("NETHERITE_INGOT", (int) Math.ceil(2 * greatWorkMultiplier / 10.0));
            return out;
        }
        Map<String, Integer> b = baseStageBill(t, stage);
        if (t == Type.WALLS && "warband".equalsIgnoreCase(governmentId == null ? "" : governmentId)) {
            Map<String, Integer> out = new LinkedHashMap<>();
            out.put("OAK_LOG", b.getOrDefault("STONE_BRICKS", 0) + b.getOrDefault("COBBLESTONE", 0));
            if (b.containsKey("IRON_BARS")) out.put("IRON_BARS", b.get("IRON_BARS"));
            return out;
        }
        return b;
    }

    /** Builder-days for a stage (day-scale by construction, §30.7). */
    public static double stageSize(Type t, int stage, double scale) {
        double base = switch (t) {
            case INTER_CLAIM_ROAD -> 6; case WALLS -> 8; case CATHEDRAL -> 14;
            case GRAND_HARBOR -> 12; case AQUEDUCT_GRANARY -> 9; case FACTION_HALL -> 12;
            case GREAT_WORK -> 20;
        };
        return base * Math.max(0.25, scale) * (1.0 + 0.25 * stage);
    }

    /** R20: concurrency cap by population tier. */
    public static int maxConcurrent(String tier, int hamlet, int town, int city) {
        return switch (tier == null ? "" : tier.toUpperCase()) {
            case "HAMLET" -> hamlet; case "TOWN" -> town; case "CITY" -> city;
            default -> 0;
        };
    }

    /** §30.6 allocation: survival first, job floor second, projects take the remainder in priority order. Returns builders per project id. */
    public static Map<String, Integer> allocate(int citizens, int survivalNeed, int jobFloorPercent,
                                                List<String> projectIdsInPriority, List<Integer> stageDemands) {
        Map<String, Integer> out = new LinkedHashMap<>();
        int afterSurvival = Math.max(0, citizens - Math.max(0, survivalNeed));
        int floorKeep = (int) Math.ceil(citizens * Math.max(0, Math.min(100, jobFloorPercent)) / 100.0);
        int pool = Math.max(0, afterSurvival - Math.min(afterSurvival, floorKeep - Math.max(0, citizens - afterSurvival) > 0 ? 0 : 0));
        // Job floor is a share of ALL citizens kept on jobs/desks; survival workers are part of that work, so pool = citizens - max(survival, floor).
        pool = Math.max(0, citizens - Math.max(Math.max(0, survivalNeed), floorKeep));
        for (int i = 0; i < projectIdsInPriority.size(); i++) {
            int want = i < stageDemands.size() ? Math.max(0, stageDemands.get(i)) : 0;
            int give = Math.min(pool, want);
            out.put(projectIdsInPriority.get(i), give);
            pool -= give;
        }
        return out;
    }

    /** R22 joint split: shares by recorded agreement; default even. Last partner absorbs rounding. */
    public static Map<String, Double> splitBill(double total, List<String> partners, Map<String, Double> shares) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (partners.isEmpty()) return out;
        double assigned = 0;
        for (int i = 0; i < partners.size(); i++) {
            double amt;
            if (i == partners.size() - 1) amt = Math.round((total - assigned) * 100.0) / 100.0;
            else {
                double share = shares != null && shares.containsKey(partners.get(i))
                        ? shares.get(partners.get(i)) : 1.0 / partners.size();
                amt = Math.round(total * share * 100.0) / 100.0;
                assigned += amt;
            }
            out.put(partners.get(i), amt);
        }
        return out;
    }

    public static double salvageValue(double standingStageBillValue, double fraction) {
        return Math.max(0, standingStageBillValue) * Math.max(0, Math.min(1, fraction));
    }

    public static double repairBill(double damagedStageBillValue, double fraction) {
        return Math.max(0, damagedStageBillValue) * Math.max(0, Math.min(1, fraction));
    }

    /** Ruin adoption credit (§30.8): standing stages credited only when type + stage geometry match. */
    public static int adoptionCredit(Type ruinType, int ruinStagesStanding, Type newType, boolean geometryMatches) {
        if (ruinType != newType || !geometryMatches) return 0;
        return Math.max(0, Math.min(ruinStagesStanding, newType.stages));
    }

    /** §30.11/R26: speed applies to faction members on completed, undamaged project-road segments — on foot or on a ridden horse. */
    public static boolean roadSpeedApplies(boolean masterEnabled, boolean isMember, boolean segmentComplete,
                                           boolean segmentDamaged, boolean onRoadSurface) {
        return masterEnabled && isMember && segmentComplete && !segmentDamaged && onRoadSurface;
    }

    /** One stage per cycle at most (§30.7): surplus builder-days never bank. */
    public static double progressAfterCycle(double progress, double allocatedBuilders, double rateFraction, double stageSize) {
        double gain = Math.max(0, allocatedBuilders) * Math.max(0, Math.min(0.5, rateFraction));
        return Math.min(Math.max(0, stageSize), progress + gain);
    }
    public static boolean stageCompletes(double progress, double stageSize) { return progress >= stageSize && stageSize > 0; }
}
