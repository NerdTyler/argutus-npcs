package com.argutus.npcs.logic;

/**
 * §M/IA-2 (NPCs 1.5.36, patch N-1) — the quest posting flow's PURE
 * decision logic, extracted so the money discipline is unit-pinned
 * without a server: gates are judged BEFORE any escrow moves, and a
 * registerQuest refusal unwinds as cancel + refund, mirroring the
 * Director's existing refund discipline for failed contract posts.
 */
public final class QuestPostFlow {
    private QuestPostFlow() {}

    /** What the flow does after registerQuest answers. */
    public enum OnRegister { KEEP, CANCEL_AND_REFUND, REFUND_ONLY, NOTHING }

    /**
     * The pre-withdrawal gate conjunction. EVERY term must hold before
     * the caller withdraws escrow from the treasury: the feature is on,
     * the runway rule is not suspending Director posting, the Director
     * spend gate (directorCanSpend / reserve floor — the caller's own
     * rail, passed in as its verdict) allows it, and the module's
     * questPostingAllowed (per-quest cap + daily budget, IA-5) allows it.
     */
    public static boolean mayWithdraw(boolean enabled, boolean runwaySuspended, boolean directorGateOk, boolean moduleAllowed) {
        return enabled && !runwaySuspended && directorGateOk && moduleAllowed;
    }

    /** A manual (ruler) posting is not Director-capped and not runway-suspended — module caps + treasury balance bind instead. */
    public static boolean mayWithdrawManual(boolean enabled, boolean moduleAllowed, boolean treasuryCovers) {
        return enabled && moduleAllowed && treasuryCovers;
    }

    /**
     * registerQuest's verdict decides the unwind: registered → the
     * posting stands; refused with a live contract → cancel the OPEN
     * contract AND refund its escrow to the treasury; refused with no
     * contract (the post itself failed) → refund only.
     */
    public static OnRegister onRegister(boolean registered, boolean contractPosted) {
        if (registered) return OnRegister.KEEP;
        return contractPosted ? OnRegister.CANCEL_AND_REFUND : OnRegister.REFUND_ONLY;
    }

    /** A reward is postable only as a positive amount (module caps are judged through questPostingAllowed, not here). */
    public static boolean rewardPostable(double reward) {
        return reward > 0 && Double.isFinite(reward);
    }
}
