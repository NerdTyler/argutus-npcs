package com.argutus.npcs.logic;

/**
 * Annexation rules (SPEC §49, Tyler orders 2026-11-29 10:41 +
 * the 10:44 Director amendment): the pure decisions behind
 * /town annex, the Director's annexation evaluation, and the
 * transfer itself. Bukkit-free; TownManager gathers the live
 * facts (claim ownership read through the Factions hook at call
 * time, town cap, parties in flight) and executes the plan this
 * class computes.
 *
 * The law, in one paragraph: rename follows ownership (§48), and
 * annexation is how ownership of a TOWN changes — your faction
 * must own the claim under the town's center (the ground is the
 * title deed), the town counts toward your town cap, no fee is
 * charged (the war was the price), a LIVING faction's capital is
 * never annexable (its record id IS its faction id — the §36
 * invariant), a dead faction's capital is a free city that joins
 * under a NEW town id, the mayor seat falls vacant, and a town
 * with an exploration party out cannot change hands mid-flight.
 */
public final class AnnexMath {
    private AnnexMath() {}

    /** Annex proposals queue like claim proposals (§47): at most this many pending per faction. */
    public static final int MAX_QUEUE = 5;

    /** The live facts the verdict is judged from. Gathered fresh at EVERY check — propose, confirm, approval, execution. */
    public record Facts(boolean ownTown, boolean centerOwned, boolean targetCapital,
                        boolean victimFactionAlive, boolean atCap, boolean partyOut) {}

    public enum Verdict { OK, OWN_TOWN, LIVING_CAPITAL, CENTER_NOT_OWNED, AT_CAP, PARTY_OUT }

    /**
     * Judge eligibility. Precedence is deliberate: OWN_TOWN first
     * (nothing to annex), then LIVING_CAPITAL (a living faction's
     * capital refuses outright — the center-ownership question
     * never even arises), then the title deed (CENTER_NOT_OWNED),
     * then the cap, then the party in flight.
     */
    public static Verdict judge(Facts f) {
        if (f.ownTown()) return Verdict.OWN_TOWN;
        if (f.targetCapital() && f.victimFactionAlive()) return Verdict.LIVING_CAPITAL;
        if (!f.centerOwned()) return Verdict.CENTER_NOT_OWNED;
        if (f.atCap()) return Verdict.AT_CAP;
        if (f.partyOut()) return Verdict.PARTY_OUT;
        return Verdict.OK;
    }

    /** Who may carry a Director-initiated annexation out — Tyler's 2026-11-29 10:44 amendment, as a pure decision. */
    public enum Permission { AUTONOMOUS, PROPOSAL, NONE }

    /**
     * The Director's permission split: a Director-initiated
     * annexation executes AUTONOMOUSLY only when the faction has
     * NO human player member; with any human member it may only
     * file a PROPOSAL (which never auto-executes — "present"
     * means the faction HAS humans, not that one is online).
     * A non-Director initiation (the leader's own /town annex)
     * needs no Director permission at all: NONE.
     */
    public static Permission permission(boolean directorInitiated, boolean hasHumanMember) {
        if (!directorInitiated) return Permission.NONE;
        return hasHumanMember ? Permission.PROPOSAL : Permission.AUTONOMOUS;
    }

    /**
     * The transfer plan the runtime executes: what the town record
     * looks like after the move. The mayor seat is vacated in
     * EVERY annexation (mayorKindAfter is always "NONE") — a
     * foreign mayor does not keep office under new rule; the
     * annexer's government refills the seat by its normal §36
     * paths. Only a CAPITAL annexation remaps the town id (the
     * old id was the dead faction's id — it must not survive as
     * a town id under new ownership, and the annexer's own
     * capital keeps its id = annexer faction id invariant).
     */
    public record TransferPlan(boolean remapTownId, String townIdAfter, boolean capitalAfter,
                               String mayorKindAfter, boolean remapCitizens) {}

    public static TransferPlan plan(boolean targetCapital, String oldTownId, String newTownId) {
        if (targetCapital) return new TransferPlan(true, newTownId, false, "NONE", true);
        return new TransferPlan(false, oldTownId, false, "NONE", false);
    }

    /**
     * The townId a citizen record must carry after the transfer.
     * Only the capital remap rewrites ids: a record whose
     * EFFECTIVE town (blank reads as its owner's capital, §36)
     * is the annexed capital moves to the new town id — stated
     * explicitly, because under the annexer a blank would read
     * as the ANNEXER's capital. Every other record (citizens of
     * other towns, non-capital transfers) keeps its id verbatim.
     */
    public static String transferredTownId(String recordTownId, String recordOwnerId,
                                           String oldTownId, TransferPlan plan) {
        if (!plan.remapCitizens()) return recordTownId;
        String effective = recordTownId == null || recordTownId.isBlank() ? recordOwnerId : recordTownId;
        return oldTownId.equals(effective) ? plan.townIdAfter() : recordTownId;
    }

    // ------------------------------------------------------------ proposal queue entries ("townId,day", the claimQueue format)

    public static String queueEntry(String townId, long day) { return townId + "," + day; }

    public static String queueTownId(String entry) {
        if (entry == null) return "";
        int i = entry.indexOf(',');
        return i < 0 ? entry : entry.substring(0, i);
    }

    public static long queueDay(String entry) {
        if (entry == null) return -1;
        int i = entry.indexOf(',');
        if (i < 0) return -1;
        try { return Long.parseLong(entry.substring(i + 1).trim()); } catch (NumberFormatException e) { return -1; }
    }
}
