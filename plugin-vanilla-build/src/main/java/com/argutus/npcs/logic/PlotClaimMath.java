package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * CLAIM-FOR-PLOT math (SPEC §47, Tyler order 2026-11-29 08:06 EST:
 * "Have the director claim if need be"). Pure logic for the
 * auto-plot fallback: when NO plot inside the faction's owned
 * claims passes the relaxed judge, the Director may claim the
 * nearest suitable unclaimed plot's footprint — under exactly the
 * mandate and budget discipline of any Director claim buy.
 *
 * THE PLAN IS PRE-FLIGHT AND ATOMIC on the caps: the whole
 * footprint's cost is checked against the per-action cap (each
 * chunk buy is one action at the claim cost), the DAILY cap
 * (pass spending + the full footprint cost must fit — if the
 * daily cap would run out mid-footprint the plan is BLOCKED and
 * NOTHING is claimed; there are no partial-footprint claims and
 * no partial designations), and the faction claim cap. Treasury
 * sufficiency is a runtime rail (treasuryWithdraw per chunk, the
 * failed chunk refunded — the directorBuyClaim pattern); chunks
 * already bought when a later chunk fails stay the faction's
 * (they are ordinary claims, not a partial plot), the plot is
 * simply not designated and the fallback retries next pass.
 *
 * Mandate table (the claim-buy discipline):
 *   VICEROY — buys outright when the plan fits the caps.
 *   STEWARD — buys within the same caps (its approved scope).
 *   ADVISOR — NEVER spends: the plan is QUEUE (one QUEUE_CLAIM
 *             proposal per unowned footprint chunk; the leader's
 *             approval buys them through the existing rails).
 *   OFF     — BLOCKED.
 */
public final class PlotClaimMath {
    private PlotClaimMath() {}

    /** The build engine's project cell edge (blocks) — a plot footprint is PLOT_SIZE × PLOT_SIZE. */
    public static final int PLOT_SIZE = 11;

    public enum Mode { BUY, QUEUE, BLOCKED }

    /**
     * The fallback plan. chunksToBuy counts only chunks not already
     * owned; totalCost = chunksToBuy × the per-chunk claim cost.
     * brake names the cap that refused a BLOCKED plan (null otherwise).
     */
    public record Plan(Mode mode, int chunksToBuy, double totalCost, String brake) {}

    /**
     * Chunk coordinates ("cx,cz" as int pairs) intersecting the
     * PLOT_SIZE × PLOT_SIZE footprint whose origin (min corner) is
     * (ox, oz) — 1 chunk when the footprint sits inside one chunk,
     * up to 4 when it straddles both axes. Sorted by cx then cz so
     * purchase order is deterministic.
     */
    public static List<int[]> footprintChunks(int ox, int oz) {
        List<int[]> out = new ArrayList<>(4);
        int x0 = ox >> 4, x1 = (ox + PLOT_SIZE - 1) >> 4;
        int z0 = oz >> 4, z1 = (oz + PLOT_SIZE - 1) >> 4;
        for (int cx = x0; cx <= x1; cx++)
            for (int cz = z0; cz <= z1; cz++)
                out.add(new int[]{cx, cz});
        return out;
    }

    /**
     * Decide the fallback for one winning plot.
     *
     * @param mandate      the Director's effective mandate
     * @param chunksNeeded footprint chunks not already owned (≥ 0)
     * @param claimCost    the per-chunk claim cost (npc-faction.claim-cost — the existing claim rail)
     * @param spentToday   the Director's shared daily ledger so far (both passes, §46)
     * @param actionCap    per-action cap; each chunk buy is one action
     * @param dailyCap     daily cap; the FULL footprint must fit or nothing is claimed
     * @param claimCount   the faction's current claim count
     * @param claimCap     the faction claim cap (&lt; 0 = no cap, the claimForFaction contract)
     */
    public static Plan plan(FactionDirectorMath.Mandate mandate, int chunksNeeded, double claimCost,
                            double spentToday, double actionCap, double dailyCap,
                            int claimCount, int claimCap) {
        int need = Math.max(0, chunksNeeded);
        double cost = Math.max(0, claimCost);
        double total = need * cost;
        if (mandate == null || mandate == FactionDirectorMath.Mandate.OFF)
            return new Plan(Mode.BLOCKED, need, total, "MANDATE_OFF");
        if (need == 0) return new Plan(Mode.BUY, 0, 0, null);   // footprint already fully owned — designate, spend nothing
        if (mandate == FactionDirectorMath.Mandate.ADVISOR)
            return new Plan(Mode.QUEUE, need, total, null);     // ADVISOR proposes, never spends
        // VICEROY / STEWARD: buy outright, but only if the WHOLE footprint fits every cap.
        if (cost > Math.max(0, actionCap))
            return new Plan(Mode.BLOCKED, need, total, "ACTION_CAP");
        if (spentToday + total > Math.max(0, dailyCap))
            return new Plan(Mode.BLOCKED, need, total, "DAILY_CAP");
        if (claimCap >= 0 && claimCount + need > claimCap)
            return new Plan(Mode.BLOCKED, need, total, "AT_CAP");
        return new Plan(Mode.BUY, need, total, null);
    }
}
