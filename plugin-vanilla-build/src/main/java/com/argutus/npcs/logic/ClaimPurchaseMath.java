package com.argutus.npcs.logic;

/**
 * VICEROY outright claim purchases (SPEC §54, NPCs 1.5.16) — the
 * pure math behind Tyler's ruling (2026-11-29 12:12: "Make
 * VICEROY buy claims outright"). Until §54 the Director's
 * QUEUE_CLAIM step was player-faction law as "NEVER a purchase —
 * land is the leader's signature" (GrowthLoopMath §25.12). §54
 * reverses that for the VICEROY mandate ONLY: a VICEROY Director
 * buys its expansion target outright; every other mandate still
 * queues for the leader's signature.
 *
 * Prices are ArgutusFactions' own tiered claim cost — the hook
 * reads the tier prices LIVE from Factions' config
 * (land.claim-cost-tier1/2/3, land.claim-cost as the tier-3
 * fallback default) so there is no second price table here. The
 * tier BOUNDARIES below mirror Factions' ClaimCost constants
 * (TIER2_MIN_CLAIMS 10, TIER3_MIN_CLAIMS 20) and its founding
 * exemption (a faction holding 0 chunks claims free) — structure,
 * not prices.
 *
 * Bukkit-free: money is doubles, counts are claim counts.
 */
public final class ClaimPurchaseMath {
    private ClaimPurchaseMath() {}

    /** A faction holding this many chunks or more pays tier 2 (mirrors Factions ClaimCost). */
    public static final int TIER2_MIN_CLAIMS = 10;

    /** A faction holding this many chunks or more pays tier 3 (mirrors Factions ClaimCost). */
    public static final int TIER3_MIN_CLAIMS = 20;

    /** Tier price for the NEXT claim, given how many chunks the faction already holds. */
    public static double tierCost(int currentClaims, double tier1, double tier2, double tier3) {
        if (currentClaims < TIER2_MIN_CLAIMS) return Math.max(0, tier1);
        if (currentClaims < TIER3_MIN_CLAIMS) return Math.max(0, tier2);
        return Math.max(0, tier3);
    }

    /** What a claim actually charges: the founding claim (holding 0 chunks) is free, else the tier price. */
    public static double chargeFor(int currentClaims, double tier1, double tier2, double tier3) {
        if (currentClaims <= 0) return 0;
        return tierCost(currentClaims, tier1, tier2, tier3);
    }

    /** What the Director does with its expansion step: VICEROY buys, every other mandate queues. */
    public enum Verdict { BUY, QUEUE }

    /** The §54 mandate verdict — player factions only (NPC factions buy under EXPAND_TERRITORY already). */
    public static Verdict verdict(FactionDirectorMath.Mandate mandate) {
        return mandate == FactionDirectorMath.Mandate.VICEROY ? Verdict.BUY : Verdict.QUEUE;
    }

    /**
     * The spend gate, mirroring §50's mandate gating exactly: the
     * Director budget law (action cap + daily cap, via
     * FactionDirectorMath.withinBudget) AND the reserve floor
     * binding the slice (treasury − cost must stay at or above the
     * floor). A free claim (cost 0) always passes.
     */
    public static boolean canAfford(double cost, double spentToday, double actionCap, double dailyCap,
                                    double treasury, double reserveFloor) {
        if (cost <= 0) return true;
        if (!FactionDirectorMath.withinBudget(cost, spentToday, actionCap, dailyCap)) return false;
        return treasury - cost >= reserveFloor;
    }

    /** Why a purchase was refused, for the Director book's PAUSED line (BUDGET checked before FLOOR, as in §50). */
    public static String refusalReason(double cost, double spentToday, double actionCap, double dailyCap,
                                       double treasury, double reserveFloor) {
        if (!FactionDirectorMath.withinBudget(cost, spentToday, actionCap, dailyCap))
            return "exceeds the Director budget caps";
        if (treasury - cost < reserveFloor) return "would breach the reserve floor";
        return "";
    }
}
