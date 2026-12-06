package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Transport network math (SPEC §24.5/§24.6): ONE fare/toll family for
 * all three modes — roads, tunnels, subways. Tyler's locked ladder:
 * tunnels cost more to build, are safer, and may charge more;
 * subways cost most, are safest, and may charge most. Capital cost
 * and safety are what the traveler pays for.
 *
 *   mode    build cost   mob-engagement   fare cap   maintenance
 *   ROAD      1.0x          1.0x            1.0x        1.0x
 *   SHIP      1.5x          0.5x            1.25x       1.5x
 *   BRIDGE    2.0x          0.7x            1.5x        1.25x
 *   TUNNEL    3.0x          0.35x           2.0x        1.5x
 *   SUBWAY    6.0x          0.1x            3.0x        2.5x
 *
 * SHIP (v1.1) sits between road and bridge per segment: open water is
 * cheap to cross but the ship itself is a capital asset (ShipMath),
 * and its maintenance runs tunnel-grade. Port fees are tolls with
 * Mode.SHIP — same family, same caps and relations.
 *
 * A ROUTE is a list of segments; each segment has its own mode, and
 * costs/safety/fares aggregate per segment (a bridge inside a road
 * route prices and protects by bridge numbers).
 *
 * All multipliers are defaults; the runtime reads config overrides.
 * Pure logic, tested.
 */
public final class TransportMath {
    private TransportMath() {}

    public enum Mode { ROAD, SHIP, BRIDGE, TUNNEL, SUBWAY }

    public static double buildCostMultiplier(Mode m) {
        return switch (m) { case ROAD -> 1.0; case SHIP -> 1.5; case BRIDGE -> 2.0; case TUNNEL -> 3.0; case SUBWAY -> 6.0; };
    }

    /** Relative hostile-mob engagement chance for travelers/caravans (lower = safer). */
    public static double safetyFactor(Mode m) {
        return switch (m) { case ROAD -> 1.0; case SHIP -> 0.5; case BRIDGE -> 0.7; case TUNNEL -> 0.35; case SUBWAY -> 0.1; };
    }

    public static double fareCapMultiplier(Mode m) {
        return switch (m) { case ROAD -> 1.0; case SHIP -> 1.25; case BRIDGE -> 1.5; case TUNNEL -> 2.0; case SUBWAY -> 3.0; };
    }

    public static double maintenanceMultiplier(Mode m) {
        return switch (m) { case ROAD -> 1.0; case SHIP -> 1.5; case BRIDGE -> 1.25; case TUNNEL -> 1.5; case SUBWAY -> 2.5; };
    }

    /** Segment quality grade 0..3 from decay stage and upkeep state (3 = pristine). */
    public static int grade(int decayStage, int unmaintainedDays) {
        int g = 3 - Math.max(0, decayStage) - (unmaintainedDays > 0 ? 1 : 0);
        return Math.max(0, Math.min(3, g));
    }

    /** Grade scales inside the cap: a decayed tunnel cannot charge paved-subway prices. */
    public static double gradeFactor(int grade) {
        return 0.25 + 0.25 * Math.max(0, Math.min(3, grade));
    }

    /** Maximum fare/toll an operator may charge per crossing/ride for this mode at this grade. */
    public static double maxFare(Mode mode, double baseRoadCap, int grade) {
        return Math.round(baseRoadCap * fareCapMultiplier(mode) * gradeFactor(grade) * 100.0) / 100.0;
    }

    /** Who crosses: relation of the traveler to the road owner. */
    public enum Relation { MEMBER, ALLY, NEUTRAL, ENEMY }

    public static double relationMultiplier(Relation r) {
        return switch (r) { case MEMBER -> 0.0; case ALLY -> 0.5; case NEUTRAL -> 1.0; case ENEMY -> 3.0; };
    }

    /**
     * The toll actually charged: owner's set rate, clamped to the mode×grade
     * cap, scaled by the traveler's relation. Transfers only — never spawned.
     */
    public static double toll(double ownerRate, Mode mode, double baseRoadCap, int grade, Relation relation) {
        double capped = Math.min(Math.max(0, ownerRate), maxFare(mode, baseRoadCap, grade));
        return Math.round(capped * relationMultiplier(relation) * 100.0) / 100.0;
    }

    /** Revenue split: {companyShare, factionShare}. Self-built roads pay the faction 100%. */
    public static double[] split(double amount, boolean companyHeld, double companyShareFraction) {
        if (!companyHeld) return new double[]{0.0, round2(amount)};
        double company = round2(amount * Math.max(0, Math.min(1, companyShareFraction)));
        return new double[]{company, round2(amount - company)};
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /**
     * Routing preference at equal fares: subway > tunnel > road (safer
     * modes win ties — the market prefers safety when price is equal).
     * Higher score = preferred route.
     */
    public static double routeScore(Mode mode, double fare) {
        double pref = switch (mode) { case SUBWAY -> 3.0; case TUNNEL -> 2.0; case BRIDGE -> 1.5; case SHIP -> 1.25; case ROAD -> 1.0; };
        return pref * 1000.0 - Math.max(0, fare);
    }

    /** Tunnel bill of materials for a straight bore (defaults: 2 wide × 3 high). Spoil is PRODUCED, not consumed. */
    public static Map<String, Integer> tunnelBill(int length, int width, int height) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        int len = Math.max(0, length);
        bill.put("OAK_LOG", len * 2);          // supports/shoring
        bill.put("STONE_BRICKS", len * 4);     // lining
        bill.put("TORCH", Math.max(1, len / 8)); // lighting
        return bill;
    }

    /** Spoil (stone/dirt/gravel) a tunnel produces, hauled back to the origin material chest. */
    public static int tunnelSpoil(int length, int width, int height) {
        return Math.max(0, length) * Math.max(1, width) * Math.max(1, height);
    }

    /** Subway = tunnel bill + the rail bill on top. */
    public static Map<String, Integer> subwayBill(int length, int width, int height) {
        Map<String, Integer> bill = tunnelBill(length, width, height);
        int len = Math.max(0, length);
        bill.put("RAIL", len);
        bill.put("POWERED_RAIL", Math.max(1, len / 8));
        bill.put("REDSTONE_TORCH", Math.max(1, len / 8));
        bill.put("IRON_INGOT", len / 2);
        return bill;
    }

    // ---------- bridges ----------

    public enum BridgeTier { WOOD, STONE, IRON }

    /** Max unsupported span per construction tier (config defaults in SPEC §24.6). */
    public static int maxUnsupportedSpan(BridgeTier tier) {
        return switch (tier) { case WOOD -> 8; case STONE -> 16; case IRON -> 32; };
    }

    /** Pylons needed for a span: one support every max-span interval beyond the first. */
    public static int pylonsNeeded(int span, BridgeTier tier) {
        if (span <= 0) return 0;
        int max = maxUnsupportedSpan(tier);
        return Math.max(0, (span - 1) / max);
    }

    /**
     * Bridge bill: deck + railings per span block, plus pylons that reach
     * the floor (pylonDepth = water/ravine depth at the support point).
     * A span whose floor is unreachable (too deep / lava) is refused by
     * the planner before this bill is ever quoted — stop-and-report.
     */
    public static Map<String, Integer> bridgeBill(int span, BridgeTier tier, int pylonDepth, String deckMaterial) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        int s = Math.max(0, span);
        String deck = deckMaterial == null ? "OAK_PLANKS" : deckMaterial;
        bill.put(deck, s * 3);                       // 3-wide deck
        bill.put("OAK_FENCE", s * 2);                // railings both sides
        bill.put("TORCH", Math.max(1, s / 8));
        int pylons = pylonsNeeded(s, tier);
        if (pylons > 0) {
            String pylonMat = tier == BridgeTier.WOOD ? "OAK_LOG" : "STONE_BRICKS";
            bill.merge(pylonMat, pylons * Math.max(1, pylonDepth) * 4, Integer::sum); // 2x2 pylon shafts (merge: deck may share the material)
        }
        if (tier == BridgeTier.IRON) bill.put("IRON_BLOCK", Math.max(1, s / 8));
        return bill;
    }

    /** Toll-post booth bill (one per road end / border crossing). */
    public static Map<String, Integer> tollPostBill(String primaryMaterial) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        bill.put(primaryMaterial == null ? "COBBLESTONE" : primaryMaterial, 24);
        bill.put("OAK_LOG", 4);
        bill.put("OAK_PLANKS", 12);
        bill.put("TORCH", 2);
        return bill;
    }
}
