package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.FactionDirectorMath.Mandate;
import static com.argutus.npcs.logic.PlotClaimMath.*;

/**
 * §47 (1.5.12) claim-for-plot: footprint chunk math + the
 * pre-flight claim plan. The plan's core promise is ATOMICITY on
 * the caps — if the whole footprint does not fit, the mode is
 * BLOCKED and the runtime claims NOTHING (no partial-footprint
 * claims, no partial designations).
 */
class PlotClaimMathTest {

    // ------------------------------------------------ footprint chunks

    @Test void footprintInsideOneChunkIsOneChunk() {
        var chunks = footprintChunks(3, 3);            // blocks 3..13, all inside chunk (0,0)
        assertEquals(1, chunks.size());
        assertArrayEquals(new int[]{0, 0}, chunks.get(0));
    }

    @Test void footprintStraddlingBothAxesIsFourChunks() {
        var chunks = footprintChunks(10, 10);          // blocks 10..20 cross x=16 and z=16
        assertEquals(4, chunks.size());
        assertArrayEquals(new int[]{0, 0}, chunks.get(0));
        assertArrayEquals(new int[]{0, 1}, chunks.get(1));
        assertArrayEquals(new int[]{1, 0}, chunks.get(2));
        assertArrayEquals(new int[]{1, 1}, chunks.get(3));
    }

    @Test void footprintStraddlingOneAxisIsTwoChunks() {
        var chunks = footprintChunks(13, 3);           // crosses x=16 only
        assertEquals(2, chunks.size());
        assertArrayEquals(new int[]{0, 0}, chunks.get(0));
        assertArrayEquals(new int[]{1, 0}, chunks.get(1));
    }

    @Test void footprintHandlesNegativeCoordinates() {
        var chunks = footprintChunks(-5, -5);          // blocks -5..5 cross chunk -1 and 0 on both axes
        assertEquals(4, chunks.size());
        assertArrayEquals(new int[]{-1, -1}, chunks.get(0));
        assertArrayEquals(new int[]{0, 0}, chunks.get(3));
    }

    // ------------------------------------------------ the plan

    /** VICEROY buys outright when the whole footprint fits every cap — at the per-chunk claim cost. */
    @Test void viceroyBuysAffordableFootprintAtClaimCost() {
        var p = plan(Mandate.VICEROY, 3, 50, 0, 200, 400, 10, 100);
        assertEquals(Mode.BUY, p.mode());
        assertEquals(3, p.chunksToBuy());
        assertEquals(150, p.totalCost());              // 3 chunks × 50 — the existing claim rail's price
        assertNull(p.brake());
    }

    /** STEWARD buys within its caps — same table, same caps. */
    @Test void stewardBuysWithinCaps() {
        var p = plan(Mandate.STEWARD, 2, 50, 100, 200, 400, 10, 100);
        assertEquals(Mode.BUY, p.mode());
        assertEquals(100, p.totalCost());
    }

    /** ADVISOR proposes and NEVER spends: mode QUEUE, however affordable the footprint is. */
    @Test void advisorQueuesWithoutSpending() {
        var p = plan(Mandate.ADVISOR, 4, 50, 0, 200, 400, 10, 100);
        assertEquals(Mode.QUEUE, p.mode());
        assertEquals(4, p.chunksToBuy());
    }

    @Test void mandateOffIsBlocked() {
        var p = plan(Mandate.OFF, 2, 50, 0, 200, 400, 10, 100);
        assertEquals(Mode.BLOCKED, p.mode());
        assertEquals("MANDATE_OFF", p.brake());
    }

    /**
     * THE atomicity test: the daily cap can cover SOME of the
     * footprint but not all of it — the plan is BLOCKED (DAILY_CAP),
     * so the runtime claims nothing partial and designates nothing.
     */
    @Test void dailyCapExhaustionMidFootprintBlocksTheWholeBuy() {
        // 4 chunks × 50 = 200 needed; 250 already spent of a 400 daily cap → only 150 of headroom.
        var p = plan(Mandate.VICEROY, 4, 50, 250, 200, 400, 10, 100);
        assertEquals(Mode.BLOCKED, p.mode());
        assertEquals("DAILY_CAP", p.brake());
        // Exactly at the cap fits (caps are inclusive, as withinBudget has always read them).
        var exact = plan(Mandate.VICEROY, 4, 50, 200, 200, 400, 10, 100);
        assertEquals(Mode.BUY, exact.mode());
    }

    /** The per-action cap binds each chunk buy: a claim cost above it blocks even a 1-chunk footprint. */
    @Test void perActionCapBindsEachChunk() {
        var p = plan(Mandate.VICEROY, 1, 50, 0, 40, 400, 10, 100);
        assertEquals(Mode.BLOCKED, p.mode());
        assertEquals("ACTION_CAP", p.brake());
    }

    @Test void claimCapBindsTheFootprint() {
        var p = plan(Mandate.VICEROY, 3, 50, 0, 200, 400, 98, 100);
        assertEquals(Mode.BLOCKED, p.mode());
        assertEquals("AT_CAP", p.brake());
        // A negative cap is the claimForFaction contract for "no cap".
        var uncapped = plan(Mandate.VICEROY, 3, 50, 0, 200, 400, 98, -1);
        assertEquals(Mode.BUY, uncapped.mode());
    }

    /** A footprint already fully owned needs no purchase at any mandate that may act. */
    @Test void fullyOwnedFootprintBuysNothing() {
        var p = plan(Mandate.VICEROY, 0, 50, 0, 200, 400, 10, 100);
        assertEquals(Mode.BUY, p.mode());
        assertEquals(0, p.chunksToBuy());
        assertEquals(0, p.totalCost());
    }

    /** The fallback never fires its buy when an in-claim plot exists — that decision is the caller's;
     *  here: a zero-need plan is the only no-spend BUY, and QUEUE/BUY both require need > 0 to spend. */
    @Test void stewardRespectsTheSameDailyCapAsViceroy() {
        var p = plan(Mandate.STEWARD, 4, 50, 250, 200, 400, 10, 100);
        assertEquals(Mode.BLOCKED, p.mode());
        assertEquals("DAILY_CAP", p.brake());
    }
}
