package com.argutus.npcs.logic;

import java.util.UUID;

/**
 * NPCs 1.5.36 seam (b) — the Director claim-first protocol, NPCs' half of
 * Factions SPEC §U1 §10. Before a Director claim action, the faction's shared
 * (unitary) state is judged FRESH through the Factions seam:
 *
 *   1. judgeFresh must return a live shared record — if the seam is absent,
 *      down, or the record unreadable, the Director does NOT claim
 *      (refuse-don't-guess);
 *   2. a claim action that spends faction-global standing (a claim purchase
 *      against the one treasury) must first CLAIM the act in the shared
 *      record (claim-first), so two Directors of one unitary faction on two
 *      servers can never double-fire the same faction-global act.
 *
 * Physical, per-world Director acts (plots, citizens, projects on this
 * server's own towns) are NOT gated here — §10 leaves them per-world.
 */
public final class DirectorClaimGate {

    private DirectorClaimGate() { }

    /** The Factions-side seam as NPCs consumes it (reflective in FactionsHook). */
    public interface SharedFactionJudge {
        /** @return true when a fresh shared record for the faction could be judged. */
        boolean judgeFresh(UUID factionId);
        /** @return true when this caller claimed the faction-global act in the record first. */
        boolean claimGlobalAct(UUID factionId, String actKey, String dayStamp);
    }

    public enum Verdict { PROCEED, REFUSE_SEAM_DOWN, REFUSE_ALREADY_CLAIMED }

    /**
     * The whole protocol in one decision: seam down → refuse; act already
     * claimed by a Director (either server) → refuse; otherwise proceed.
     */
    public static Verdict judge(SharedFactionJudge judge, UUID factionId, String actKey, String dayStamp) {
        if (judge == null || factionId == null) return Verdict.REFUSE_SEAM_DOWN;
        boolean fresh;
        try {
            fresh = judge.judgeFresh(factionId);
        } catch (RuntimeException e) {
            return Verdict.REFUSE_SEAM_DOWN;
        }
        if (!fresh) return Verdict.REFUSE_SEAM_DOWN;
        boolean claimed;
        try {
            claimed = judge.claimGlobalAct(factionId, actKey, dayStamp);
        } catch (RuntimeException e) {
            return Verdict.REFUSE_SEAM_DOWN;
        }
        return claimed ? Verdict.PROCEED : Verdict.REFUSE_ALREADY_CLAIMED;
    }
}
