package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Citizen maintenance arithmetic (SPEC §60, NPCs 1.5.19) —
 * Tyler's orders 2026-11-29 13:14–13:16 EST: "will the npcs
 * maintain the claimed chunks" → citizens do the work, for
 * citizen towns and player-led faction towns alike → "go".
 *
 * A completed building's recorded block map (the placed-blocks
 * record the build system persists on its project) is the
 * design truth. This class is the pure diff: recorded map vs
 * observed map in, repair bill + damage counts out. Bukkit-free:
 * positions are "dx,dy,dz" keys relative to the project origin,
 * materials are names.
 *
 * THE INVARIANT: only recorded positions can ever appear in
 * the bill. A position absent from the record is invisible to
 * maintenance — never billed, never restored, never touched,
 * whatever the world shows there. And a recorded position is
 * only ever restored when what stands there now is replaceable
 * (air / vegetation, the build engine's own placement rule):
 * a position occupied by a DIFFERENT solid block is counted
 * as altered damage but never billed — replacing it could
 * mean tearing out a player's own block, and maintenance
 * never does that.
 */
public final class MaintenanceMath {
    private MaintenanceMath() {}

    /** Material names that are "no block" for design purposes — a recorded air entry is a design gap (a doorway), never damage and never a bill line. */
    private static final Set<String> AIRS = Set.of("AIR", "CAVE_AIR", "VOID_AIR");

    /** One recorded block: relative offsets from the project origin + the material the design says belongs there. */
    public record BlockEntry(int dx, int dy, int dz, String material) {
        public String key() { return dx + "," + dy + "," + dz; }
        public String encode() { return dx + "," + dy + "," + dz + "," + material; }
    }

    /**
     * Parse one recorded layout entry "dx,dy,dz,MATERIAL".
     * Empty for anything malformed — the caller skips it,
     * exactly as the build engine skips entries it cannot parse.
     */
    public static Optional<BlockEntry> parseEntry(String entry) {
        if (entry == null) return Optional.empty();
        String[] parts = entry.split(",");
        if (parts.length != 4) return Optional.empty();
        try {
            int dx = Integer.parseInt(parts[0].trim());
            int dy = Integer.parseInt(parts[1].trim());
            int dz = Integer.parseInt(parts[2].trim());
            String mat = parts[3].trim();
            if (mat.isEmpty()) return Optional.empty();
            return Optional.of(new BlockEntry(dx, dy, dz, mat));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * The diff outcome for one scanned window of one building.
     *
     * @param missing     recorded positions whose block is gone (observed replaceable) — the restorable damage, in record order
     * @param alteredKeys recorded positions occupied by a different solid block — damage, but NEVER billed or restored
     * @param intactKeys  recorded positions observed exactly as designed
     * @param bill        the repair bill: recorded material → count, aggregated over {@code missing}
     */
    public record Diff(List<BlockEntry> missing, List<String> alteredKeys, List<String> intactKeys,
                       Map<String, Integer> bill) {
        /** Total detected damage in the window: restorable + altered. Unobserved positions are not damage — unknown is not broken. */
        public int damageCount() { return missing.size() + alteredKeys.size(); }
    }

    /**
     * Diff the recorded design against what was observed.
     *
     * @param recorded    key → designed material, for the scanned window (positions outside the window are simply absent)
     * @param observed    key → current material, ONLY for positions actually observed (loaded chunks); a recorded
     *                    position absent here is unknown and counts as nothing
     * @param replaceable material names the engine may place into (air + vegetation) — a recorded block observed
     *                    as one of these is missing; observed as anything else solid, it is altered
     */
    public static Diff diff(Map<String, String> recorded, Map<String, String> observed, Set<String> replaceable) {
        List<BlockEntry> missing = new ArrayList<>();
        List<String> altered = new ArrayList<>();
        List<String> intact = new ArrayList<>();
        Map<String, Integer> bill = new LinkedHashMap<>();
        if (recorded != null) {
            for (var e : recorded.entrySet()) {
                String key = e.getKey();
                String want = e.getValue();
                if (want == null || AIRS.contains(want)) continue; // a recorded air is never damage, whatever stands there
                String now = observed == null ? null : observed.get(key);
                if (now == null) continue; // not observed (unloaded / outside the window): unknown, not damage
                if (now.equals(want)) { intact.add(key); continue; }
                if (replaceable != null && replaceable.contains(now)) {
                    // The designed block is gone and the spot is open: restorable.
                    String[] p = key.split(",");
                    try {
                        missing.add(new BlockEntry(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), want));
                    } catch (RuntimeException ex) {
                        altered.add(key); // an unparseable key can be reported but never billed
                        continue;
                    }
                } else {
                    altered.add(key); // a different solid stands there: damage, hands off
                }
            }
        }
        // §75 (1.5.38): the bill aggregates bed-aware — a missing bed
        // PAIR is one bed (placing it restores both cells), so the
        // repair bill never double-counts a real bed. The scan itself
        // compares material NAMES only, so a slept-in bed (same
        // material, changed block state) reads INTACT by construction.
        bill.putAll(BedMath.billOf(missing.stream().map(BlockEntry::encode).toList()));
        return new Diff(missing, altered, intact, bill);
    }

    /** Aggregate a repair bill over entries: recorded material → count, in encounter order. Air entries never bill. Bed pairs bill once (§75). */
    public static Map<String, Integer> billOf(Iterable<BlockEntry> entries) {
        List<String> enc = new ArrayList<>();
        if (entries != null) for (BlockEntry e : entries) {
            if (e == null || e.material() == null) continue;
            enc.add(e.encode());
        }
        return BedMath.billOf(enc);
    }

    // ------------------------------------------------------------ round-robin scan window

    /** One scan window over a building's recorded entries: start index + how many entries this pass may look at. */
    public record Window(int start, int count) {}

    /**
     * The window for this pass: {@code cap} entries starting at the
     * cursor (wrapping is the caller's walk — indices are taken
     * modulo the total). A cap of 0 scans nothing; an empty
     * building scans nothing.
     */
    public static Window window(int total, int cursor, int cap) {
        if (total <= 0 || cap <= 0) return new Window(0, 0);
        int start = Math.floorMod(cursor, total);
        return new Window(start, Math.min(cap, total));
    }

    /** Where the next pass resumes: cursor + what this pass scanned, wrapped over the building's size. */
    public static int advanceCursor(int total, int cursor, int scanned) {
        if (total <= 0) return 0;
        return Math.floorMod(cursor + Math.max(0, scanned), total);
    }
}
