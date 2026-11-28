package com.argutus.npcs.logic;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Director AUTO-PLOT + AUTO-PLAN math (SPEC §25.7 amendment, Tyler
 * ruling 2026-11-28): a VICEROY-mandate player-faction Director whose
 * leader opted in may (a) select a build plot inside the faction's
 * ALREADY-OWNED claims and (b) auto-approve projects from the STANDARD
 * government template queue. Pure logic — the runtime gathers
 * candidates, this class judges them.
 *
 * The planner's existing checks are applied UNCHANGED: inside owned
 * claims only (NEVER new land — claims stay queue-only at every
 * mandate), no player-placed blocks / no structures in the footprint,
 * terrain delta within building.max-terrain-delta-blocks, cut depth
 * within building.max-cut-depth-blocks, no overlap with existing
 * plots/projects. Selection is nearest-valid-to-HQ, deterministic on
 * ties.
 */
public final class AutoPlotMath {
    private AutoPlotMath() {}

    /** One candidate plot origin as surveyed by the runtime. */
    public record Candidate(int x, int z, boolean inOwnedClaim, boolean occupiedByBlocks,
                            int terrainDelta, int cutDepth, boolean overlapsExisting) {}

    /** Why a candidate was rejected, or null when it passes every planner check. */
    public static String rejectionReason(Candidate c, int maxTerrainDelta, int maxCutDepth) {
        if (c == null) return "NO_CANDIDATE";
        if (!c.inOwnedClaim()) return "OUTSIDE_OWNED_CLAIMS";       // auto-plot NEVER claims new land
        if (c.occupiedByBlocks()) return "PLAYER_BLOCKS_OR_STRUCTURE"; // Core placed-block law + structures: untouchable
        if (c.overlapsExisting()) return "OVERLAPS_EXISTING_PLOT";
        if (c.terrainDelta() > Math.max(0, maxTerrainDelta)) return "TERRAIN_TOO_STEEP";
        if (c.cutDepth() > Math.max(0, maxCutDepth)) return "CUT_TOO_DEEP";
        return null;
    }

    public static boolean isValid(Candidate c, int maxTerrainDelta, int maxCutDepth) {
        return rejectionReason(c, maxTerrainDelta, maxCutDepth) == null;
    }

    /**
     * Nearest valid candidate to HQ wins; ties break by lower x, then
     * lower z, so the choice is deterministic and testable. Returns
     * null when no candidate passes — the Director then does nothing
     * (and logs why), it never relaxes a check to force a plot.
     */
    public static Candidate selectNearest(List<Candidate> candidates, int hqX, int hqZ,
                                          int maxTerrainDelta, int maxCutDepth) {
        Candidate best = null;
        long bestDist = Long.MAX_VALUE;
        for (Candidate c : candidates == null ? List.<Candidate>of() : candidates) {
            if (!isValid(c, maxTerrainDelta, maxCutDepth)) continue;
            long dx = (long) c.x() - hqX, dz = (long) c.z() - hqZ;
            long dist = dx * dx + dz * dz;
            if (best == null || dist < bestDist
                    || (dist == bestDist && (c.x() < best.x() || (c.x() == best.x() && c.z() < best.z())))) {
                best = c;
                bestDist = dist;
            }
        }
        return best;
    }

    /**
     * AUTO-PLAN: the next stock template to auto-approve, consuming
     * the TownPlanner queue IN ORDER (houses → industry → doctrine
     * overlay → market stall → warehouse → signature → town hall) as
     * a multiset against completed counts, skipping any template with
     * a project already active. Custom/player-captured blueprints are
     * NEVER in this queue — they still need explicit leader/officer
     * approval (amendment scope). Returns null when the queue is done.
     */
    public static String nextStockTemplate(List<String> queueOrder, Map<String, Integer> completedCounts,
                                           Set<String> activeTemplates) {
        if (queueOrder == null) return null;
        Map<String, Integer> remaining = new java.util.HashMap<>(completedCounts == null ? Map.of() : completedCounts);
        for (String template : queueOrder) {
            int done = remaining.getOrDefault(template, 0);
            if (done > 0) { remaining.put(template, done - 1); continue; }
            if (activeTemplates != null && activeTemplates.contains(template)) continue;
            return template;
        }
        return null;
    }
}
