package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * §75 (NPCs 1.5.38) — REAL BEDS. Pure half: bed-pair geometry over
 * layout/record entry lists ("dx,dy,dz,MATERIAL" strings, the one
 * entry shape Templates, BuildEngine and §60 all share).
 *
 * The change: every template's registered bed was a WHITE_WOOL +
 * RED_WOOL pair. From 1.5.38 the layout carries TWO RED_BED entries
 * per pair — one per cell of the one real bed — so a player can
 * sleep in it / set spawn on it in an emergency (Tyler, 2026-12-01).
 * The colour call: RED_BED reads the white/red pair. The bed's
 * ANCHOR is the pair's FOOT cell (the lower coordinate along the
 * pair's axis — every shipped template runs its pairs along +x at
 * y=1, so foot = smaller x); housing math never read the layout
 * materials, so capacity/bedRef/§52 units are untouched by the
 * representation change (pinned in BedMathTest).
 *
 * Migration helpers live here too: wool-pair detection + per-pair
 * record conversion for the boot-time pass (BuildEngine shell).
 */
public final class BedMath {

    private BedMath() {}

    /** The one bed material every converted pair becomes. */
    public static final String BED_MATERIAL = "RED_BED";

    /** Any *_BED material (beds of every colour share the two-cell shape). */
    public static boolean isBed(String material) {
        return material != null && material.endsWith("_BED");
    }

    /** The two wool colours a pre-1.5.38 registered bed pair is made of. */
    public static boolean isBedWool(String material) {
        return "WHITE_WOOL".equals(material) || "RED_WOOL".equals(material);
    }

    /** One parsed entry: "dx,dy,dz,MATERIAL" (offsets may be absolute for roads/ships — callers restrict kinds). */
    public record Entry(int dx, int dy, int dz, String material, String raw) {
        public String key() { return dx + "," + dy + "," + dz; }
        public String withMaterial(String mat) { return dx + "," + dy + "," + dz + "," + mat; }
    }

    public static Entry parse(String raw) {
        if (raw == null) return null;
        String[] p = raw.split(",");
        if (p.length != 4) return null;
        try {
            return new Entry(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()),
                    Integer.parseInt(p[2].trim()), p[3].trim(), raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static List<Entry> parseAll(List<String> entries) {
        List<Entry> out = new ArrayList<>();
        if (entries == null) return out;
        for (String s : entries) {
            Entry e = parse(s);
            if (e != null) out.add(e);
        }
        return out;
    }

    private static boolean adjacent(Entry a, Entry b) {
        if (a.dy() != b.dy()) return false;
        return Math.abs(a.dx() - b.dx()) + Math.abs(a.dz() - b.dz()) == 1;
    }

    /** Foot = the pair's anchor: smaller x, then smaller z (deterministic from the entry set alone). */
    private static Entry footOf(Entry a, Entry b) {
        if (a.dx() != b.dx()) return a.dx() < b.dx() ? a : b;
        return a.dz() <= b.dz() ? a : b;
    }

    /** Facing of the bed placed foot→head, as a Bukkit BlockFace name. */
    public static String facingOf(Entry foot, Entry head) {
        if (head.dx() > foot.dx()) return "EAST";
        if (head.dx() < foot.dx()) return "WEST";
        if (head.dz() > foot.dz()) return "SOUTH";
        return "NORTH";
    }

    /** A registered bed: two adjacent same-material bed entries. */
    public record BedPair(Entry foot, Entry head) {
        public String facing() { return facingOf(foot, head); }
        public String material() { return foot.material(); }
    }

    /** All bed pairs in an entry list (greedy adjacent pairing, list order). */
    public static List<BedPair> bedPairs(List<String> entries) {
        List<Entry> beds = new ArrayList<>();
        for (Entry e : parseAll(entries)) if (isBed(e.material())) beds.add(e);
        List<BedPair> out = new ArrayList<>();
        boolean[] used = new boolean[beds.size()];
        for (int i = 0; i < beds.size(); i++) {
            if (used[i]) continue;
            for (int j = i + 1; j < beds.size(); j++) {
                if (used[j]) continue;
                if (beds.get(i).material().equals(beds.get(j).material()) && adjacent(beds.get(i), beds.get(j))) {
                    Entry f = footOf(beds.get(i), beds.get(j));
                    Entry h = f == beds.get(i) ? beds.get(j) : beds.get(i);
                    out.add(new BedPair(f, h));
                    used[i] = used[j] = true;
                    break;
                }
            }
        }
        return out;
    }

    /** The pair containing the entry at key "dx,dy,dz", or null. */
    public static BedPair pairContaining(List<String> entries, String key) {
        for (BedPair p : bedPairs(entries)) {
            if (p.foot().key().equals(key) || p.head().key().equals(key)) return p;
        }
        return null;
    }

    /** A pre-1.5.38 wool bed pair: one WHITE_WOOL + one RED_WOOL, adjacent, same y. */
    public record WoolPair(Entry foot, Entry head) {}

    /** All wool bed pairs in a stored record (migration candidates). */
    public static List<WoolPair> woolPairs(List<String> entries) {
        List<Entry> wools = new ArrayList<>();
        for (Entry e : parseAll(entries)) if (isBedWool(e.material())) wools.add(e);
        List<WoolPair> out = new ArrayList<>();
        boolean[] used = new boolean[wools.size()];
        for (int i = 0; i < wools.size(); i++) {
            if (used[i]) continue;
            for (int j = i + 1; j < wools.size(); j++) {
                if (used[j]) continue;
                Entry a = wools.get(i), b = wools.get(j);
                if (!a.material().equals(b.material()) && adjacent(a, b)) {
                    Entry f = footOf(a, b);
                    Entry h = f == a ? b : a;
                    out.add(new WoolPair(f, h));
                    used[i] = used[j] = true;
                    break;
                }
            }
        }
        return out;
    }

    /**
     * Convert ONE wool pair in a stored entry list to two RED_BED
     * entries at the same positions (list positions preserved). The
     * caller converts pair-by-pair so a deferred pair's record stays
     * wool until its world swap lands (idempotent by state: a list
     * with no wool pairs converts nothing).
     */
    public static List<String> replacePair(List<String> entries, WoolPair pair) {
        List<String> out = new ArrayList<>(entries.size());
        for (String s : entries) {
            Entry e = parse(s);
            if (e != null && (e.key().equals(pair.foot().key()) || e.key().equals(pair.head().key()))) {
                out.add(e.withMaterial(BED_MATERIAL));
            } else {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * §60 bill aggregation, bed-aware: a missing bed pair is ONE bed
     * on the repair bill, not two — placing the bed restores both
     * cells. Non-bed entries count as before. Input/output are the
     * "dx,dy,dz,MATERIAL" entry shape MaintenanceMath already uses.
     */
    public static Map<String, Integer> billOf(List<String> missingEntries) {
        Map<String, Integer> bill = new LinkedHashMap<>();
        List<Entry> beds = new ArrayList<>();
        for (String s : missingEntries) {
            Entry e = parse(s);
            if (e == null) continue;
            if (isBed(e.material())) { beds.add(e); continue; }
            if ("AIR".equals(e.material()) || "CAVE_AIR".equals(e.material()) || "VOID_AIR".equals(e.material())) continue;
            bill.merge(e.material(), 1, Integer::sum);
        }
        boolean[] counted = new boolean[beds.size()];
        for (int i = 0; i < beds.size(); i++) {
            if (counted[i]) continue;
            counted[i] = true;
            for (int j = i + 1; j < beds.size(); j++) {
                if (!counted[j] && beds.get(i).material().equals(beds.get(j).material())
                        && adjacent(beds.get(i), beds.get(j))) {
                    counted[j] = true; // the pair bills once
                    break;
                }
            }
            bill.merge(beds.get(i).material(), 1, Integer::sum);
        }
        return bill;
    }
}
