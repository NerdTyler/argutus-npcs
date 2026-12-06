package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * Capital / town SITE SURVEY math (SPEC §42, Tyler order
 * 2026-11-28 19:15 EST: "make it easier for npc factions to form
 * too, start generating chunks to explore for them"). Pure logic —
 * the runtime (build/SiteSurvey) walks the world and samples the
 * terrain; this class owns the enumeration, the suitability
 * predicate and the chunk-generation budget accounting, so every
 * rule is testable without a server.
 *
 * THE OLD SURVEY (pre-§42, for the audit trail): findCapitalLocation
 * rolled a RANDOM annulus around world spawn — 40 tries
 * (npc-faction.capital-search-tries), uniform angle, distance
 * uniform in [750, 1500] — and SKIPPED every candidate whose chunk
 * was not already loaded. It never sampled terrain at all: no
 * water check, no slope check, nothing. On a quiet server almost
 * no chunk 750+ blocks out is loaded at daily-cycle time, so all
 * 40 rolls routinely skipped and seeding reported "no suitable
 * land" on perfectly good wilderness. Non-deterministic, not
 * resumable, and blind.
 *
 * THE §42 SURVEY:
 *   - DETERMINISTIC SPIRAL: candidates are plot centers on a
 *     square spiral around the search center, step
 *     director.seeding.site-search-step-blocks, out to
 *     director.seeding.site-search-max-radius. A persisted cursor
 *     (NpcFactionStore.seedSurveyCursor) resumes the walk across
 *     daily cycles; a bounded window is evaluated per cycle.
 *   - GENERATED FIRST: within a cycle's window, candidates in
 *     already-generated chunks are judged before any chunk is
 *     generated, so generation is spent only when the free
 *     candidates run out.
 *   - GENERATION BUDGET: evaluating a candidate whose plot chunks
 *     are ungenerated costs one budget unit per NEW chunk, hard
 *     capped per daily cycle (director.seeding.chunk-generation-
 *     budget). The survey runs on the daily cycle only — never on
 *     the tick loop — so the cap is also the perf bound.
 *   - RELAXED SUITABILITY (the terraform ruling, §35): a founding
 *     party can fell trees and level ±terraform-cap per column,
 *     so FOREST and GENTLE SLOPES qualify. A plot is provably
 *     levelable iff its sampled ground range fits the envelope
 *     maxY − minY ≤ 2 × cap (grade at the midpoint; every column
 *     within cap of it). Hard rejects: water or lava at the plot
 *     (terraform can never remove liquids), another faction's
 *     claim at the plot (ownership is title, not distance), world
 *     spawn protection, and slopes beyond the envelope.
 *   - NO DISTANCE LAW (Tyler ruling 2026-11-28 20:32 EST: "Allow
 *     cities to be whatever distance apart"): there is NO
 *     minimum-separation, buffer or respectful-distance check
 *     anywhere in this predicate — settlements may sit at any
 *     distance, including adjacent. SPEC §42.5 lists every
 *     distance rule that existed on the founding surface and its
 *     disposition, rule by rule.
 */
public final class SiteSurveyMath {
    private SiteSurveyMath() {}

    /**
     * Everything the predicate needs to know about one candidate
     * plot, sampled by the runtime. groundMinY/groundMaxY span the
     * NON-LIQUID ground samples only; groundSamples == 0 means
     * every sampled column was liquid (or nothing could be
     * sampled).
     */
    public record Facts(boolean waterPresent, boolean lavaPresent, boolean claimedByOther,
                        boolean insideSpawnProtection,
                        int groundMinY, int groundMaxY, int groundSamples) {}

    /** Why a candidate was refused (SUITABLE = it was not). */
    public enum Verdict {
        SUITABLE, CLAIMED_BY_OTHER, WATER_AT_PLOT, LAVA_AT_PLOT,
        INSIDE_SPAWN_PROTECTION, NO_GROUND_SAMPLES, SLOPE_BEYOND_ENVELOPE
    }

    /**
     * Judge one candidate. Precedence is fixed (claims, liquids,
     * spawn protection, samples, slope) so a refusal reason is
     * stable for the log. There is deliberately NO distance
     * parameter — see the class header's no-distance law.
     */
    public static Verdict judge(Facts f, int terraformCap) {
        if (f == null) return Verdict.NO_GROUND_SAMPLES;
        if (f.claimedByOther()) return Verdict.CLAIMED_BY_OTHER;
        if (f.waterPresent()) return Verdict.WATER_AT_PLOT;
        if (f.lavaPresent()) return Verdict.LAVA_AT_PLOT;
        if (f.insideSpawnProtection()) return Verdict.INSIDE_SPAWN_PROTECTION;
        if (f.groundSamples() <= 0) return Verdict.NO_GROUND_SAMPLES;
        if (!levelable(f.groundMinY(), f.groundMaxY(), terraformCap)) return Verdict.SLOPE_BEYOND_ENVELOPE;
        return Verdict.SUITABLE;
    }

    /**
     * The §35 levelling envelope, proved not guessed: site prep
     * moves each column toward a single grade by at most cap
     * blocks (cut above, fill below), so a plot can be levelled
     * iff SOME grade is within cap of every sampled column —
     * exactly when maxY − minY ≤ 2 × cap (grade at the midpoint).
     */
    public static boolean levelable(int minY, int maxY, int cap) {
        if (cap < 0) cap = 0;
        return (long) maxY - (long) minY <= 2L * cap;
    }

    // ------------------------------------------------------------ the spiral

    /** Ring of candidate n: max(|dx|, |dz|) of its grid cell. */
    public static int ringOf(long n) {
        if (n <= 0) return 0;
        int r = (int) Math.ceil((Math.sqrt(n + 1.0) - 1.0) / 2.0);
        if (r < 1) r = 1;
        while ((2L * r + 1) * (2L * r + 1) <= n) r++;
        while (r > 1 && (2L * r - 1) * (2L * r - 1) > n) r--;
        return r;
    }

    /**
     * The n-th cell of the square spiral (n = 0 is the center,
     * then east, then counter-clockwise). Deterministic and total:
     * indices 0 .. (2k+1)²−1 enumerate every cell with
     * max(|dx|,|dz|) ≤ k exactly once.
     */
    public static int[] spiralOffset(long n) {
        if (n <= 0) return new int[]{0, 0};
        int r = ringOf(n);
        long start = (2L * r - 1) * (2L * r - 1);
        long k = n - start;                    // 0 .. 8r−1 within the ring
        if (k < 2L * r) return new int[]{r, (int) (-(r - 1) + k)};        // east edge, north
        k -= 2L * r;
        if (k < 2L * r) return new int[]{(int) (r - 1 - k), r};           // north edge, west
        k -= 2L * r;
        if (k < 2L * r) return new int[]{-r, (int) (r - 1 - k)};          // west edge, south
        k -= 2L * r;
        return new int[]{(int) (-r + 1 + k), -r};                          // south edge, east
    }

    /** Total candidate cells whose center lies within maxRadiusBlocks at the given step. */
    public static long cellsWithin(int maxRadiusBlocks, int stepBlocks) {
        if (stepBlocks <= 0) return 1;
        long k = Math.max(0, maxRadiusBlocks / stepBlocks);
        long side = 2 * k + 1;
        return side * side;
    }

    /** Approximate distance (blocks) of candidate n from the search center. */
    public static int approxRadius(long n, int stepBlocks) {
        return ringOf(n) * Math.max(0, stepBlocks);
    }

    /**
     * Evaluation order for one cycle's window: indices of
     * already-generated candidates first (stable), ungenerated
     * after — generation budget is spent only when the free
     * candidates are exhausted.
     */
    public static int[] evaluationOrder(boolean[] generated) {
        List<Integer> out = new ArrayList<>(generated.length);
        for (int i = 0; i < generated.length; i++) if (generated[i]) out.add(i);
        for (int i = 0; i < generated.length; i++) if (!generated[i]) out.add(i);
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    // ------------------------------------------------------------ the generation budget

    /**
     * Per-daily-cycle chunk-generation budget. trySpend is
     * ATOMIC: a candidate needing more chunks than remain is
     * refused whole (nothing spent), so the cap can never be
     * exceeded and a starved candidate simply waits for the
     * next cycle's fresh budget.
     */
    public static final class Budget {
        private final int cap;
        private int spent;

        public Budget(int cap) { this.cap = Math.max(0, cap); }

        public boolean trySpend(int chunks) {
            if (chunks <= 0) return true;
            if (spent + chunks > cap) return false;
            spent += chunks;
            return true;
        }

        public int cap() { return cap; }
        public int spent() { return spent; }
        public int remaining() { return cap - spent; }
    }
}
