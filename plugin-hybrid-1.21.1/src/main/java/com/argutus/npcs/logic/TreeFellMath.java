package com.argutus.npcs.logic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * §70.12 (NPCs 1.5.38) — WHOLE-TREE FELLING at the build step.
 * Pure half: given a SURVEY of the tree around the cell a build
 * step needs (cell key "x,y,z" → material / registry-record /
 * in-claim facts, gathered by the SitePrep shell), decide exactly
 * which cells the step may clear.
 *
 * The design intent (§70.3, §35's tree rule): a NATURALLY GENERATED
 * tree intersecting the footprint inside the project's own claim
 * is felled WHOLE — trunk plus connected canopy — and the harvest
 * rides the haul rail into the project chest. Natural-vs-placed
 * evidence is the placed-block RECORD (ArgutusCore's tracker,
 * read through CoreHook): a cell with a record is player work.
 *
 * Rails (pinned in TreeFellTest):
 *  - a recorded log is never cleared and never traversed;
 *  - a recorded TRUNK BASE protects the whole tree (a player-
 *    planted sapling grows into a tree whose base cell still
 *    carries the sapling's placement record);
 *  - out-of-claim cells are never cleared and never traversed
 *    for clearing — a straddling tree loses only its in-claim
 *    part;
 *  - only logs and leaves are ever in a plan; every other
 *    material is untouched by construction.
 */
public final class TreeFellMath {

    private TreeFellMath() {}

    /** Survey facts for one cell. Absent from the map = unknown / not surveyed (never cleared, blocks traversal). */
    public record Cell(String material, boolean registryPlaced, boolean inClaim) {}

    /**
     * @param clearLogs   log cells to fell (haul: one item of the log's material each)
     * @param clearLeaves leaf cells to clear (the shell collects their natural drops)
     * @param logHaul     material → felled log count
     * @param protectedTree true when nothing may be cleared because the tree is player work
     * @param note        machine reason: FELLED / STRADDLE / LEAF_ONLY / PLACED_TREE / ENTRY_NOT_CLEARABLE / NOT_A_TREE
     */
    public record Plan(List<String> clearLogs, List<String> clearLeaves, Map<String, Integer> logHaul,
                       boolean protectedTree, String note) {}

    private static final Plan EMPTY = new Plan(List.of(), List.of(), Map.of(), false, "NOT_A_TREE");

    private static int[] parseKey(String key) {
        String[] p = key.split(",");
        return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
    }

    private static String key(int x, int y, int z) { return x + "," + y + "," + z; }

    private static boolean clearable(Cell c) {
        return c != null && c.inClaim() && !c.registryPlaced();
    }

    public static Plan plan(Map<String, Cell> survey, String entryKey) {
        if (survey == null || entryKey == null) return EMPTY;
        Cell entry = survey.get(entryKey);
        if (entry == null || !(TerraformMath.isLog(entry.material()) || TerraformMath.isLeaves(entry.material()))) {
            return EMPTY;
        }
        // Discovery: the whole connected tree (logs + leaves, 26-neighbourhood),
        // regardless of record/claim — judgement needs the tree's full extent.
        Set<String> tree = new HashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        tree.add(entryKey);
        queue.add(entryKey);
        while (!queue.isEmpty()) {
            int[] c = parseKey(queue.poll());
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                String nk = key(c[0] + dx, c[1] + dy, c[2] + dz);
                if (tree.contains(nk)) continue;
                Cell n = survey.get(nk);
                if (n != null && (TerraformMath.isLog(n.material()) || TerraformMath.isLeaves(n.material()))) {
                    tree.add(nk);
                    queue.add(nk);
                }
            }
        }
        List<String> logs = new ArrayList<>();
        List<String> leaves = new ArrayList<>();
        for (String k : tree) {
            Cell c = survey.get(k);
            if (TerraformMath.isLog(c.material())) logs.add(k); else leaves.add(k);
        }
        if (logs.isEmpty()) {
            // Canopy without a trunk in survey: cell-local clear, as §70.3 shipped.
            if (clearable(entry)) {
                return new Plan(List.of(), List.of(entryKey), Map.of(), false, "LEAF_ONLY");
            }
            return new Plan(List.of(), List.of(), Map.of(), false, "ENTRY_NOT_CLEARABLE");
        }
        // Bases: a log whose cell directly below is not a component log.
        // The shell surveys the below-cell of every log, so an absent
        // below-cell means ground/absent — a base either way.
        Set<String> logSet = new HashSet<>(logs);
        for (String lk : logs) {
            int[] c = parseKey(lk);
            String belowKey = key(c[0], c[1] - 1, c[2]);
            if (logSet.contains(belowKey)) continue;
            Cell self = survey.get(lk);
            if (self != null && self.registryPlaced()) {
                return new Plan(List.of(), List.of(), Map.of(), true, "PLACED_TREE");
            }
        }
        // Clearing component: from the entry, through clearable logs
        // (and through leaves for reach when the entry is a leaf).
        Set<String> clearLogs = new HashSet<>();
        Set<String> reached = new HashSet<>();
        ArrayDeque<String> q = new ArrayDeque<>();
        reached.add(entryKey);
        q.add(entryKey);
        while (!q.isEmpty()) {
            String cur = q.poll();
            Cell cc = survey.get(cur);
            if (cc != null && TerraformMath.isLog(cc.material()) && clearable(cc)) clearLogs.add(cur);
            int[] c = parseKey(cur);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                String nk = key(c[0] + dx, c[1] + dy, c[2] + dz);
                if (reached.contains(nk) || !tree.contains(nk)) continue;
                Cell n = survey.get(nk);
                boolean traverse = TerraformMath.isLeaves(n.material())
                        || (TerraformMath.isLog(n.material()) && clearable(n));
                if (traverse) { reached.add(nk); q.add(nk); }
            }
        }
        // Canopy: discovered leaves within Chebyshev 2 of a cleared log, clearable only.
        Set<String> clearLeaves = new HashSet<>();
        for (String lk : clearLogs) {
            int[] c = parseKey(lk);
            for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                String nk = key(c[0] + dx, c[1] + dy, c[2] + dz);
                Cell n = survey.get(nk);
                if (n != null && TerraformMath.isLeaves(n.material()) && clearable(n)) clearLeaves.add(nk);
            }
        }
        if (TerraformMath.isLeaves(entry.material()) && clearable(entry)) clearLeaves.add(entryKey);
        if (clearLogs.isEmpty() && clearLeaves.isEmpty()) {
            return new Plan(List.of(), List.of(), Map.of(), false, "ENTRY_NOT_CLEARABLE");
        }
        Map<String, Integer> haul = new LinkedHashMap<>();
        for (String lk : clearLogs) haul.merge(survey.get(lk).material(), 1, Integer::sum);
        boolean straddle = false;
        for (String lk : logs) if (!clearLogs.contains(lk)) { straddle = true; break; }
        List<String> cl = new ArrayList<>(clearLogs);
        List<String> cf = new ArrayList<>(clearLeaves);
        cl.sort(null);
        cf.sort(null);
        return new Plan(cl, cf, haul, false, straddle ? "STRADDLE" : "FELLED");
    }
}
