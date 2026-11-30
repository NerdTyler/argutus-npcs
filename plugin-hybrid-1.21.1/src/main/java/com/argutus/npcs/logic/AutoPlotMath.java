package com.argutus.npcs.logic;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Director AUTO-PLOT + AUTO-PLAN math (SPEC §25.7 amendment, Tyler
 * ruling 2026-11-28; RELAXED by SPEC §47, Tyler orders 2026-11-29
 * 08:06 EST: "Have it find one even if it has trees, outside my
 * wall" / "Have the director claim if need be"). Pure logic — the
 * runtime gathers candidates, this class judges them.
 *
 * THE §47 JUDGE. Candidates are judged on GROUND facts sampled
 * with SitePrep's (§35) column discipline — the scan steps down
 * through air, logs, leaves and vegetation to the natural ground —
 * so a tree is something site prep CLEARS, never a rejection:
 *
 *   - vegetation/trees: NOT a rejection (the {@code vegetated}
 *     fact is carried for the log line only);
 *   - slope: the §42 levelling envelope on GROUND heights —
 *     levelable iff groundDelta ≤ 2 × terraform cap
 *     (SiteSurveyMath.levelable, the proved standard). This
 *     REPLACES the pre-§47 canopy-height checks
 *     (building.max-terrain-delta-blocks / max-cut-depth-blocks),
 *     under which a tree's canopy inflated the measured delta
 *     and rejected every forested plot;
 *   - genuine rejects, unchanged in kind: water or lava at the
 *     plot (terraform can never remove liquids), another
 *     faction's claim, a plot occupied by structures / worked
 *     blocks (never demolish a build to make a plot), and
 *     overlap with an existing plot/project.
 *
 * Two ownership modes share every other check: the IN-CLAIM judge
 * ({@link #rejectionReason}) additionally requires the plot to sit
 * inside the faction's owned claims; the FALLBACK judge
 * ({@link #fallbackRejectionReason}) judges unclaimed land the
 * Director may claim for the plot (§47 claim fallback — foreign
 * ownership still rejects in both).
 *
 * AUTO-PLAN is unchanged from §25.7: see {@link #nextStockTemplate}.
 */
public final class AutoPlotMath {
    private AutoPlotMath() {}

    /**
     * One candidate plot origin as surveyed by the runtime.
     * groundDelta is the GROUND height range across the footprint
     * (canopy excluded by the sampling discipline); vegetated
     * records trees/vegetation present — informational only.
     */
    public record Candidate(int x, int z, boolean inOwnedClaim, boolean foreignClaim,
                            boolean liquidPresent, boolean occupiedByBlocks, boolean vegetated,
                            int groundDelta, boolean overlapsExisting) {}

    /** Why a candidate was rejected, or null when it passes. Shared core; ownership mode differs. */
    private static String judge(Candidate c, int terraformCap, boolean requireOwned) {
        if (c == null) return "NO_CANDIDATE";
        if (c.foreignClaim()) return "FOREIGN_CLAIM";               // ownership is title — both modes
        if (requireOwned && !c.inOwnedClaim()) return "OUTSIDE_OWNED_CLAIMS";
        if (c.liquidPresent()) return "WATER_OR_LAVA_AT_PLOT";      // terraform can never remove liquids
        if (c.occupiedByBlocks()) return "PLAYER_BLOCKS_OR_STRUCTURE"; // never demolish a build for a plot
        if (c.overlapsExisting()) return "OVERLAPS_EXISTING_PLOT";
        if (!SiteSurveyMath.levelable(0, Math.max(0, c.groundDelta()), terraformCap)) return "SLOPE_BEYOND_ENVELOPE";
        return null;
    }

    /** The in-claim judge: the plot must sit inside the faction's owned claims. */
    public static String rejectionReason(Candidate c, int terraformCap) {
        return judge(c, terraformCap, true);
    }

    /** The §47 fallback judge: unclaimed land the Director may claim for the plot. */
    public static String fallbackRejectionReason(Candidate c, int terraformCap) {
        return judge(c, terraformCap, false);
    }

    public static boolean isValid(Candidate c, int terraformCap) {
        return rejectionReason(c, terraformCap) == null;
    }

    public static boolean isFallbackValid(Candidate c, int terraformCap) {
        return fallbackRejectionReason(c, terraformCap) == null;
    }

    /**
     * Nearest valid candidate to HQ wins; ties break by lower x, then
     * lower z, so the choice is deterministic and testable. Returns
     * null when no candidate passes — the Director then does nothing
     * (and logs why), it never relaxes a check to force a plot.
     */
    public static Candidate selectNearest(List<Candidate> candidates, int hqX, int hqZ, int terraformCap) {
        return select(candidates, hqX, hqZ, terraformCap, false);
    }

    /** {@link #selectNearest} under the fallback judge (unclaimed land). */
    public static Candidate selectNearestFallback(List<Candidate> candidates, int hqX, int hqZ, int terraformCap) {
        return select(candidates, hqX, hqZ, terraformCap, true);
    }

    private static Candidate select(List<Candidate> candidates, int hqX, int hqZ,
                                    int terraformCap, boolean fallback) {
        Candidate best = null;
        long bestDist = Long.MAX_VALUE;
        for (Candidate c : candidates == null ? List.<Candidate>of() : candidates) {
            String reason = fallback ? fallbackRejectionReason(c, terraformCap) : rejectionReason(c, terraformCap);
            if (reason != null) continue;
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
