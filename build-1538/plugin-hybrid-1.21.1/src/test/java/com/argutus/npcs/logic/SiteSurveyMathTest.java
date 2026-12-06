package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.SiteSurveyMath.*;

/**
 * §42 (NPCs 1.5.7, Tyler orders 2026-11-28 19:15 "make it easier
 * for npc factions to form too, start generating chunks to explore
 * for them" + 20:32 "Allow cities to be whatever distance apart"):
 * the site survey. Pinned here: the deterministic spiral (exact
 * first cells, total enumeration, cursor resume arithmetic), the
 * relaxed suitability predicate (forest/gentle slope accept —
 * terrain the §35 terraform envelope can level; water, lava,
 * foreign claims and beyond-envelope slopes refuse), the
 * generation budget (atomic spend, never over cap), the
 * generated-first evaluation order, and the NO-DISTANCE law: the
 * predicate has no distance input at all, so no separation rule
 * can hide in it.
 */
class SiteSurveyMathTest {

    // ------------------------------------------------------------ the spiral

    @Test
    void spiralStartsAtCenterAndWalksCounterClockwise() {
        int[][] expected = {
                {0, 0}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1},
                {2, -1}, {2, 0}, {2, 1}, {2, 2}, {1, 2}, {0, 2}, {-1, 2}, {-2, 2},
                {-2, 1}, {-2, 0}, {-2, -1}, {-2, -2}, {-1, -2}, {0, -2}, {1, -2}, {2, -2}};
        for (int i = 0; i < expected.length; i++)
            assertArrayEquals(expected[i], spiralOffset(i), "candidate " + i);
    }

    @Test
    void spiralEnumeratesEveryCellExactlyOnce() {
        Set<String> seen = new HashSet<>();
        long total = cellsWithin(2 * 48, 48);   // k = 2 → (2·2+1)² = 25
        assertEquals(25, total);
        for (long i = 0; i < total; i++) {
            int[] o = spiralOffset(i);
            assertTrue(Math.max(Math.abs(o[0]), Math.abs(o[1])) <= 2, "cell stays in the square");
            assertTrue(seen.add(o[0] + "," + o[1]), "no cell repeats: " + o[0] + "," + o[1]);
        }
        assertEquals(25, seen.size());
    }

    @Test
    void ringAndRadiusArithmetic() {
        assertEquals(0, ringOf(0));
        assertEquals(1, ringOf(1));
        assertEquals(1, ringOf(8));
        assertEquals(2, ringOf(9));
        assertEquals(2, ringOf(24));
        assertEquals(3, ringOf(25));
        assertEquals(3, ringOf(48));
        assertEquals(0, approxRadius(0, 48));
        assertEquals(96, approxRadius(9, 48));
        assertEquals(1, cellsWithin(0, 48));
        assertEquals(1, cellsWithin(47, 48));
        assertEquals(9, cellsWithin(48, 48));
        assertEquals(6889, cellsWithin(2000, 48), "default survey: 2000/48 = 41 rings → 83² cells");
    }

    /** Cursor resume is pure index arithmetic: a cycle that ended at endCursor restarts exactly there. */
    @Test
    void cursorResumeContinuesTheSameWalk() {
        long total = cellsWithin(2000, 48);
        long cursor = 0;
        Set<String> visited = new HashSet<>();
        while (cursor < total) {
            long windowEnd = Math.min(total, cursor + 120);   // candidates-per-cycle default
            for (long i = cursor; i < windowEnd; i++) {
                int[] o = spiralOffset(i);
                assertTrue(visited.add(o[0] + "," + o[1]), "resume never revisits a cell");
            }
            cursor = windowEnd;
        }
        assertEquals(total, visited.size(), "the resumed walk covers the whole survey exactly once");
    }

    // ------------------------------------------------------------ suitability

    private Facts facts(boolean water, boolean lava, boolean claimed, boolean spawnProt,
                        int minY, int maxY, int samples) {
        return new Facts(water, lava, claimed, spawnProt, minY, maxY, samples);
    }

    @Test
    void forestAndGentleSlopesAreSuitable() {
        // Flat forest plot (trees never reach the facts — the column scan steps through them).
        assertEquals(Verdict.SUITABLE, judge(facts(false, false, false, false, 64, 64, 25), 3));
        // Gentle slope: range 6 = exactly the ±3 envelope (grade at the midpoint).
        assertEquals(Verdict.SUITABLE, judge(facts(false, false, false, false, 61, 67, 25), 3));
        // A single ground sample is still a judgement, not a refusal.
        assertEquals(Verdict.SUITABLE, judge(facts(false, false, false, false, 70, 70, 1), 3));
    }

    @Test
    void hardRejectsStayAbsolute() {
        assertEquals(Verdict.WATER_AT_PLOT, judge(facts(true, false, false, false, 62, 62, 20), 3),
                "water at the plot refuses even when the rest is farmland-flat");
        assertEquals(Verdict.LAVA_AT_PLOT, judge(facts(false, true, false, false, 62, 62, 20), 3));
        assertEquals(Verdict.CLAIMED_BY_OTHER, judge(facts(false, false, true, false, 64, 64, 25), 3),
                "another faction's claim is title, not distance — it refuses");
        assertEquals(Verdict.INSIDE_SPAWN_PROTECTION, judge(facts(false, false, false, true, 64, 64, 25), 3));
        assertEquals(Verdict.NO_GROUND_SAMPLES, judge(facts(false, false, false, false, 0, 0, 0), 3));
        assertEquals(Verdict.NO_GROUND_SAMPLES, judge(null, 3));
    }

    @Test
    void slopeEnvelopeIsTheTerraformCapProved() {
        assertTrue(levelable(61, 67, 3), "range 6 fits ±3 around the midpoint grade");
        assertFalse(levelable(61, 68, 3), "range 7 cannot be levelled by a ±3 cap — refuses, never a guess");
        assertTrue(levelable(64, 64, 0), "a flat plot needs no levelling at all");
        assertFalse(levelable(64, 65, 0));
        assertEquals(Verdict.SLOPE_BEYOND_ENVELOPE, judge(facts(false, false, false, false, 40, 90, 25), 3),
                "a cliff face is not a capital site");
        // The envelope follows the CONFIGURED cap, not a private constant.
        assertEquals(Verdict.SUITABLE, judge(facts(false, false, false, false, 60, 70, 25), 5));
    }

    @Test
    void refusalPrecedenceIsStable() {
        assertEquals(Verdict.CLAIMED_BY_OTHER, judge(facts(true, true, true, true, 0, 0, 0), 3),
                "claims outrank liquids, spawn protection and terrain");
        assertEquals(Verdict.WATER_AT_PLOT, judge(facts(true, true, false, true, 0, 0, 0), 3));
        assertEquals(Verdict.INSIDE_SPAWN_PROTECTION, judge(facts(false, false, false, true, 0, 0, 0), 3),
                "spawn protection outranks the samples check");
    }

    // ------------------------------------------------------------ the budget

    @Test
    void budgetNeverExceedsItsCapAndSpendsAtomically() {
        Budget b = new Budget(25);
        assertTrue(b.trySpend(10));
        assertEquals(10, b.spent());
        assertEquals(15, b.remaining());
        assertFalse(b.trySpend(16), "16 > 15 remaining: refused WHOLE, nothing spent");
        assertEquals(10, b.spent(), "a refused spend leaves the budget untouched");
        assertTrue(b.trySpend(15));
        assertEquals(25, b.spent());
        assertFalse(b.trySpend(1), "cap reached: even one more chunk is refused");
        assertTrue(b.trySpend(0), "a free candidate never needs budget");
        assertEquals(0, new Budget(-5).cap(), "a negative config clamps to zero, not to an exception");
        assertFalse(new Budget(0).trySpend(1));
    }

    // ------------------------------------------------------------ evaluation order

    @Test
    void generatedCandidatesAreJudgedFirstStably() {
        int[] order = evaluationOrder(new boolean[]{false, true, false, true, true, false});
        assertArrayEquals(new int[]{1, 3, 4, 0, 2, 5}, order,
                "generated first in original order, ungenerated after in original order");
        assertArrayEquals(new int[]{0, 1}, evaluationOrder(new boolean[]{true, true}));
        assertArrayEquals(new int[]{0, 1}, evaluationOrder(new boolean[]{false, false}));
        assertArrayEquals(new int[]{}, evaluationOrder(new boolean[]{}));
    }
}
