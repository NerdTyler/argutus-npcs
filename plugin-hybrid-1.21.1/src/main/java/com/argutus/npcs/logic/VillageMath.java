package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Village polities (SPEC §64, NPCs 1.5.22 — Tyler's orders 2026-11-29
 * 14:36 "Allow npc factions to start from villager villages", 14:38
 * the polity amendment, 14:41 culture + its correction, 14:45 the
 * village church + the census fold-in + the blank-vernacular rule).
 *
 * A free village is a town-tier polity of its own: no faction, its
 * own seeded name, a stock of real buildings (the census), a purse
 * and a food store, a church nobody holds yet, and NO culture of its
 * own — culture is only ever copied from factions (heritage from
 * past holders, pressure from neighbours) and relayed, attenuated,
 * to neighbouring villages. Villages are never a culture source.
 *
 * Pure logic: the runtime (VillageManager / SiteSurvey /
 * TownManager) gathers facts and executes; this class judges.
 * Every number the brief leaves to config arrives as a parameter.
 */
public final class VillageMath {
    private VillageMath() {}

    // ------------------------------------------------------------ names

    /** Deterministic village-name pool — seeded by the village's own seed, never by a government. */
    private static final List<String> VILLAGE_NAMES = List.of(
            "Millbrook", "Ashford", "Thornwick", "Barleyford", "Stonebridge", "Elm Hollow",
            "Copperton", "Willowmere", "Harrowgate", "Fenwick", "Aldercroft", "Briarmill",
            "Hollowbrook", "Tannery Row", "Wheatfield", "Oakhurst", "Millers Rest", "Grangewick",
            "Shepherds Ford", "Bellhollow", "Carters Green", "Hedgerow", "Ploughshare", "Woolcombe");

    /** The village's own name from its seed; collisions walk the pool, then take a numeral. */
    public static String villageName(long seed, List<String> taken) {
        int n = VILLAGE_NAMES.size();
        int start = (int) Math.floorMod(seed, n);
        for (int k = 0; k < n; k++) {
            String cand = VILLAGE_NAMES.get((start + k) % n);
            if (taken == null || taken.stream().noneMatch(cand::equalsIgnoreCase)) return cand;
        }
        String base = VILLAGE_NAMES.get(start);
        for (int r = 2; ; r++) {
            String cand = base + " " + NpcTownNameMath.roman(r);
            if (taken == null || taken.stream().noneMatch(cand::equalsIgnoreCase)) return cand;
        }
    }

    /** A stable seed from world coordinates — the same ground always names the same village. */
    public static long seedFor(String world, int x, int z) {
        long h = (world == null ? "" : world).hashCode();
        h = h * 1_000_003L ^ (x * 31L + z);
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33;
        return h;
    }

    // ------------------------------------------------------------ stock & census

    /** Standing housing: free beds beyond the citizens already bedded in them. */
    public static int freeVillageBeds(int villageBeds, int beddedInVillage) {
        return Math.max(0, villageBeds - Math.max(0, beddedInVillage));
    }

    /** §52-style appraisal of the standing stock — the buyout threshold scales from this. */
    public static double stockAppraisal(int beds, int houses, double bedValue, double houseValue) {
        return Math.max(0, beds) * Math.max(0, bedValue) + Math.max(0, houses) * Math.max(0, houseValue);
    }

    /** Seeded purse / food at registration (deterministic from the village seed). */
    public static double seedPurse(long seed) { return 40 + Math.floorMod(seed, 61); }
    public static int seedFood(long seed) { return 20 + (int) Math.floorMod(seed >> 7, 31); }

    /**
     * One day of farm-surplus refill for a FREE village, from its
     * actual census (Tyler 14:45: computed from the census — farms
     * and a smithy refill faster than three houses and a well).
     * Food units first (capped by the store cap at the call site),
     * then the export value the purse gains, priced on the §50 rail.
     */
    public record Refill(int foodUnits, double exportValue) {}
    public static Refill dailyRefill(Map<String, Integer> census, double wheatPrice, double exportCapValue) {
        int farms = censusCount(census, "farms");
        int smithy = censusCount(census, "smithy");
        int pens = censusCount(census, "pens");
        int shepherd = censusCount(census, "shepherd");
        int fisher = censusCount(census, "fisher");
        int food = 2 + 3 * farms + pens + shepherd + fisher;
        double units = 2 + 2.0 * farms + 3.0 * smithy + pens;
        double value = Math.min(Math.max(0, exportCapValue), units * Math.max(0, wheatPrice));
        return new Refill(food, Math.round(value * 100.0) / 100.0);
    }

    public static int censusCount(Map<String, Integer> census, String key) {
        if (census == null) return 0;
        Integer v = census.get(key);
        return v == null ? 0 : Math.max(0, v);
    }

    /** The food-store cap a free village holds (its own granary logic, not a faction's). */
    public static int foodCap(int beds) { return 40 + 4 * Math.max(0, beds); }

    /** The purse cap a free village holds — beyond it, surplus simply isn't banked. */
    public static double purseCap() { return 500; }

    // ------------------------------------------------------------ the leaning ledger

    /** The annexation vectors. FORCE is not a points vector — seizure is judged from claims, not gratitude. */
    public enum Vector { MONEY, FOOD, RELIGION, PROTECTION, TRADE, BUILDING, KINSHIP, PROXIMITY }

    public static String key(String factionId, Vector v) { return factionId + "|" + v.name(); }

    public static double points(Map<String, Double> ledger, String factionId, Vector v) {
        if (ledger == null) return 0;
        return ledger.getOrDefault(key(factionId, v), 0.0);
    }

    /** Accrue points from a REAL flow, clamped to the vector's cap. Returns the vector's new total. */
    public static double accrue(Map<String, Double> ledger, String factionId, Vector v, double pts, double cap) {
        double next = Math.min(Math.max(0, cap), points(ledger, factionId, v) + Math.max(0, pts));
        if (next <= 0) ledger.remove(key(factionId, v)); else ledger.put(key(factionId, v), round2(next));
        return next;
    }

    /** Set a RECOMPUTED vector (proximity, kinship — stocks, not flows) to today's judged value. */
    public static void setPoints(Map<String, Double> ledger, String factionId, Vector v, double pts, double cap) {
        double next = Math.min(Math.max(0, cap), Math.max(0, pts));
        if (next <= 0) ledger.remove(key(factionId, v)); else ledger.put(key(factionId, v), round2(next));
    }

    /** A faction's total leaning: the sum over every vector. */
    public static double total(Map<String, Double> ledger, String factionId) {
        double sum = 0;
        for (Vector v : Vector.values()) sum += points(ledger, factionId, v);
        return round2(sum);
    }

    /** Every faction's total, for verdicts and displays. */
    public static Map<String, Double> totals(Map<String, Double> ledger) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (ledger == null) return out;
        for (String k : ledger.keySet()) {
            int i = k.lastIndexOf('|');
            if (i > 0) out.merge(k.substring(0, i), ledger.get(k), Double::sum);
        }
        out.replaceAll((f, v) -> round2(v));
        return out;
    }

    /** Food gratitude decays daily — a single dump fades; only sustained feeding holds its points. */
    public static void decayFood(Map<String, Double> ledger, double factor) {
        double f = Math.max(0, Math.min(1, factor));
        List<String> dead = new ArrayList<>();
        for (Map.Entry<String, Double> e : ledger.entrySet()) {
            if (!e.getKey().endsWith("|" + Vector.FOOD.name())) continue;
            double next = round2(e.getValue() * f);
            if (next < 0.05) dead.add(e.getKey()); else e.setValue(next);
        }
        dead.forEach(ledger::remove);
    }

    /** Money points from a real gift: paying the full buyout price in gifts earns the whole threshold. */
    public static double moneyPoints(double giftValue, double appraisal, double buyoutMultiple, double threshold) {
        double price = Math.max(1, appraisal * Math.max(0.1, buyoutMultiple));
        return Math.max(0, threshold) * Math.max(0, giftValue) / price;
    }

    /** Proximity points: linear falloff to the range edge, hard-capped — geography alone never annexes. */
    public static double proximityPoints(double distanceBlocks, double rangeBlocks, double cap) {
        if (distanceBlocks < 0 || rangeBlocks <= 0) return 0;
        double frac = 1.0 - Math.min(1.0, distanceBlocks / rangeBlocks);
        return round2(Math.max(0, cap) * frac);
    }

    /** Kinship: residents count once, children born there count double — the slowest, smallest vector. */
    public static double kinshipPoints(int residents, int childrenBorn, double perResident, double cap) {
        double pts = Math.max(0, residents) * Math.max(0, perResident)
                + Math.max(0, childrenBorn) * 2 * Math.max(0, perResident);
        return round2(Math.min(Math.max(0, cap), pts));
    }

    /**
     * The courtship needs modifier (Tyler 14:45): a vector supplying
     * what the village LACKS accrues faster. Food courts a farmless
     * village; building and trade court a smithless one.
     */
    public static double needsModifier(Map<String, Integer> census, Vector v, double modifier) {
        boolean lacks = switch (v) {
            case FOOD -> censusCount(census, "farms") <= 0;
            case BUILDING, TRADE -> censusCount(census, "smithy") <= 0;
            default -> false;
        };
        return lacks ? Math.max(1.0, modifier) : 1.0;
    }

    // ------------------------------------------------------------ acceptance

    /**
     * Peaceful acceptance: the leader's total reaches the threshold
     * AND strictly leads every rival by the margin. Returns the
     * accepting faction id, or null. A faction on the peace-barred
     * list (it seized this village once) can never be returned here.
     */
    public static String peacefulLeader(Map<String, Double> totals, double threshold, double margin,
                                        List<String> peaceBarred) {
        if (totals == null || totals.isEmpty()) return null;
        String best = null; double bestPts = 0, second = 0;
        for (Map.Entry<String, Double> e : totals.entrySet()) {
            if (peaceBarred != null && peaceBarred.contains(e.getKey())) continue;
            double v = e.getValue();
            if (v > bestPts) { second = bestPts; bestPts = v; best = e.getKey(); }
            else if (v > second) second = v;
        }
        if (best == null || bestPts < Math.max(0, threshold)) return null;
        if (bestPts - second < Math.max(0, margin)) return null;
        return best;
    }

    /**
     * The survey's site preference (Tyler 14:36): within one survey
     * window, a village site beats an earlier raw site; with no
     * village, the first suitable raw site stands. Indexes are
     * window positions, -1 = none found.
     */
    public static int preferredSite(int firstSuitableIdx, int firstVillageIdx) {
        return firstVillageIdx >= 0 ? firstVillageIdx : firstSuitableIdx;
    }

    // ------------------------------------------------------------ seizure

    /** Footprint geometry: the chunk square around the center chunk. Majority = strictly more than half. */
    public static int footprintChunks(int radiusChunks) {
        int side = 2 * Math.max(0, radiusChunks) + 1;
        return side * side;
    }
    public static boolean majorityHeld(int held, int footprint) {
        return footprint > 0 && held * 2 > footprint;
    }

    /** Force is ripe: the faction holds the CENTER claim and a majority of the footprint, sustained. */
    public static boolean forceReady(boolean centerHeld, int footprintHeld, int footprint,
                                     int consecutiveDays, int requiredDays) {
        return centerHeld && majorityHeld(footprintHeld, footprint)
                && consecutiveDays >= Math.max(1, requiredDays);
    }

    /** Seizure zeroes the seizer's peaceful leaning — every vector, gone. The force road stays; the gratitude road closes. */
    public static void zeroPeaceful(Map<String, Double> ledger, String factionId) {
        if (ledger == null) return;
        for (Vector v : Vector.values()) ledger.remove(key(factionId, v));
    }

    /** Arrivals/recruitment are blocked while unrest runs (bed assignment is NOT — it is judged elsewhere). */
    public static boolean unrestActive(long unrestUntilDay, long dayIndex) {
        return unrestUntilDay >= 0 && dayIndex <= unrestUntilDay;
    }

    // ------------------------------------------------------------ the village church (Tyler 14:45)

    /**
     * Church verdict from the resident congregation: the presence
     * population is plugin citizens RESIDENT in the village (bedRef
     * there) — vanilla villagers never count. A faith EARNS an
     * unclaimed church at Faith's presence share (§F9 yardstick);
     * a challenger DISPLACES the incumbent only by meeting presence
     * AND strictly exceeding the incumbent's share. Returns the
     * faith that should hold after this judgement (the incumbent
     * when nothing changes), or "" when nobody holds.
     */
    public record ChurchFacts(int residents, Map<String, Integer> adherentsByFaith, String incumbent) {}
    public static String churchHolder(ChurchFacts f, double presencePercent) {
        if (f == null || f.residents() <= 0) return f == null || f.incumbent() == null ? "" : f.incumbent();
        String inc = f.incumbent() == null ? "" : f.incumbent();
        double need = Math.max(0, presencePercent) / 100.0;
        double incShare = share(f, inc);
        String best = ""; double bestShare = 0;
        for (Map.Entry<String, Integer> e : f.adherentsByFaith().entrySet()) {
            double s = share(f, e.getKey());
            if (s > bestShare) { bestShare = s; best = e.getKey(); }
        }
        if (inc.isBlank()) return bestShare >= need && bestShare > 0 ? best : "";
        if (best.equals(inc)) return inc;
        // Displacement: presence met AND strictly greater than the incumbent's share.
        if (bestShare >= need && bestShare > incShare) return best;
        return inc;
    }
    private static double share(ChurchFacts f, String faith) {
        if (faith == null || faith.isBlank() || f.residents() <= 0) return 0;
        return (double) f.adherentsByFaith().getOrDefault(faith, 0) / f.residents();
    }
    /** Is this faith's share at/over the presence threshold right now? (The accrual gate.) */
    public static boolean churchEarned(ChurchFacts f, String faith, double presencePercent) {
        return f != null && share(f, faith) * 100.0 >= Math.max(0, presencePercent) && share(f, faith) > 0;
    }

    // ------------------------------------------------------------ culture (Amendment 2 + the 14:41 correction)

    /**
     * Culture scores: heritage (accrued under past holders, floored
     * by long holdings, decaying very slowly) + pressure (today's
     * neighbours, recomputed daily). A village ORIGINATES nothing:
     * with no heritage and no pressure every score is zero and the
     * village is culturally BLANK.
     */
    public static double cultureScore(Map<String, Double> heritage, Map<String, Double> floors,
                                      Map<String, Double> pressure, String gov) {
        double h = heritage == null ? 0 : heritage.getOrDefault(gov, 0.0);
        double fl = floors == null ? 0 : floors.getOrDefault(gov, 0.0);
        double p = pressure == null ? 0 : pressure.getOrDefault(gov, 0.0);
        return round2(Math.max(h, fl) + Math.max(0, p));
    }

    /**
     * Determination: argmax of heritage-inclusive scores. Ties go
     * to HERITAGE (the past outranks the present); a full tie keeps
     * the incumbent. All-zero returns "" — blank, never a seeded pick.
     */
    public static String determineCulture(Map<String, Double> heritage, Map<String, Double> floors,
                                          Map<String, Double> pressure, String incumbent) {
        java.util.Set<String> govs = new java.util.TreeSet<>();
        if (heritage != null) govs.addAll(heritage.keySet());
        if (floors != null) govs.addAll(floors.keySet());
        if (pressure != null) govs.addAll(pressure.keySet());
        String best = ""; double bestScore = 0, bestHeritage = -1;
        for (String g : govs) {
            double s = cultureScore(heritage, floors, pressure, g);
            if (s <= 0) continue;
            double h = Math.max(heritage == null ? 0 : heritage.getOrDefault(g, 0.0),
                    floors == null ? 0 : floors.getOrDefault(g, 0.0));
            if (s > bestScore || (s == bestScore && h > bestHeritage)
                    || (s == bestScore && h == bestHeritage && g.equals(incumbent))) {
                best = g; bestScore = s; bestHeritage = h;
            }
        }
        return best;
    }

    /** Heritage accrual under a holder, and its very slow decay toward the permanent floor once the holding ends. */
    public static void accrueHeritage(Map<String, Double> heritage, String gov, double perDay) {
        if (gov == null || gov.isBlank() || perDay <= 0) return;
        heritage.merge(gov, perDay, Double::sum);
    }
    public static void decayHeritage(Map<String, Double> heritage, Map<String, Double> floors, double dailyLoss) {
        List<String> dead = new ArrayList<>();
        for (Map.Entry<String, Double> e : heritage.entrySet()) {
            double floor = floors == null ? 0 : floors.getOrDefault(e.getKey(), 0.0);
            double next = Math.max(floor, round2(e.getValue() - Math.max(0, dailyLoss)));
            if (next <= 0 && floor <= 0) dead.add(e.getKey()); else e.setValue(next);
        }
        dead.forEach(heritage::remove);
    }
    /** A long holding stamps a permanent remnant floor: when heldDays reaches the config span, the floor rises to a fraction of current heritage. */
    public static void stampFloor(Map<String, Double> heritage, Map<String, Double> floors,
                                  String gov, long heldDays, long requiredDays, double fraction) {
        if (gov == null || gov.isBlank() || heldDays < Math.max(1, requiredDays)) return;
        double h = heritage == null ? 0 : heritage.getOrDefault(gov, 0.0);
        double stamp = round2(h * Math.max(0, Math.min(1, fraction)));
        if (stamp > 0) floors.merge(gov, stamp, Math::max);
    }

    /**
     * The flip rule: pressure flips the incumbent only when the
     * challenger's PRESSURE ALONE exceeds the incumbent's total
     * score by the margin factor, sustained for the run of days.
     * Returns the streak after today (0 = no live challenge); the
     * caller flips when the streak reaches the required run. A flip
     * never zeroes the old culture's scores — they remain as heritage.
     */
    public static int challengeStreak(String incumbent, Map<String, Double> heritage, Map<String, Double> floors,
                                      Map<String, Double> pressure, double marginFactor, int currentStreak) {
        if (incumbent == null || incumbent.isBlank() || pressure == null) return 0;
        double incTotal = cultureScore(heritage, floors, pressure, incumbent);
        double bestPressure = 0;
        for (Map.Entry<String, Double> e : pressure.entrySet()) {
            if (e.getKey().equals(incumbent)) continue;
            bestPressure = Math.max(bestPressure, Math.max(0, e.getValue()));
        }
        if (bestPressure <= 0) return 0;
        return bestPressure > incTotal * Math.max(1.0, marginFactor) ? currentStreak + 1 : 0;
    }

    /** Neighbour pressure from distance: linear falloff, like leaning proximity but uncapped by the annex threshold. */
    public static double pressureFor(double distanceBlocks, double rangeBlocks, double maxPressure) {
        return proximityPoints(distanceBlocks, rangeBlocks, maxPressure);
    }

    // ------------------------------------------------------------ building style resolution

    public enum StyleKind { CULTURE, VERNACULAR, COMMISSIONER }

    /**
     * What a build in this town resolves to (Tyler 14:41 + 14:45):
     * a village-origin town WITH a copied culture builds in that
     * culture's §19 row; a culturally BLANK village builds in
     * vanilla vernacular (its biome palette — never a §19 row,
     * never a signature landmark); any other town builds in its
     * owner's government style (the pre-§64 behaviour, unchanged).
     * `culture` is "" for ordinary towns and blank villages alike;
     * `villageScope` separates the two.
     */
    public record StyleResolution(StyleKind kind, String governmentId, String palettePrimary, String paletteSecondary) {
        public boolean landmarkAllowed() { return kind != StyleKind.VERNACULAR; }
    }
    public static StyleResolution resolveStyle(boolean villageScope, String culture, String commissionerGov, String biome) {
        if (villageScope) {
            if (culture != null && !culture.isBlank())
                return new StyleResolution(StyleKind.CULTURE, culture, "", "");
            String[] pal = vernacularPalette(biome);
            return new StyleResolution(StyleKind.VERNACULAR, "", pal[0], pal[1]);
        }
        return new StyleResolution(StyleKind.COMMISSIONER, commissionerGov == null ? "" : commissionerGov, "", "");
    }

    /**
     * The vanilla village variant palette for a biome — the blocks
     * the village itself generated with. NOT a §19 row: blank means
     * absence of influence, and this is only the local vernacular.
     */
    public static String[] vernacularPalette(String biome) {
        String b = biome == null ? "" : biome.toUpperCase();
        if (b.contains("DESERT") || b.contains("BADLANDS")) return new String[]{"SANDSTONE", "CUT_SANDSTONE"};
        if (b.contains("SNOW") || b.contains("ICE") || b.contains("FROZEN")) return new String[]{"SPRUCE_PLANKS", "SNOW_BLOCK"};
        if (b.contains("TAIGA")) return new String[]{"SPRUCE_PLANKS", "COBBLESTONE"};
        if (b.contains("SAVANNA")) return new String[]{"ACACIA_PLANKS", "COBBLESTONE"};
        if (b.contains("JUNGLE")) return new String[]{"JUNGLE_PLANKS", "MOSSY_COBBLESTONE"};
        return new String[]{"OAK_PLANKS", "COBBLESTONE"};
    }

    /** Substitute a §19 layout's style materials with a vernacular palette: the style's primary becomes the palette wall, logs stay logs. */
    public static String substitutePalette(String material, String stylePrimary, String palettePrimary, String paletteSecondary) {
        if (material == null) return null;
        if (material.equals(stylePrimary)) return palettePrimary;
        if ("STONE_BRICKS".equals(material) || "BRICKS".equals(material) || "POLISHED_DEEPSLATE".equals(material)
                || "POLISHED_DIORITE".equals(material) || "SMOOTH_STONE".equals(material) || "STONE".equals(material))
            return paletteSecondary;
        return material;
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
