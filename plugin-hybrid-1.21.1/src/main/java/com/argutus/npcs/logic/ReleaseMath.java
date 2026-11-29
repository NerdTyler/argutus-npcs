package com.argutus.npcs.logic;

/**
 * Release to the town (SPEC §38, NPCs 1.5.3 — Tyler's order
 * 2026-11-28 18:55 EST: "yes, a release to the town"). Pure logic:
 * the gate matrix for converting a player's personal WORKER
 * (ownerType PLAYER) into a citizen of the player's own faction
 * (ownerType FACTION, kind CITIZEN). The runtime (NpcManager)
 * gathers the facts; this class judges them and returns a short
 * refusal code in the CapChecks style, or null when the release
 * may proceed. NpcManager maps codes to player-facing sentences.
 *
 * THE SHAPE OF THE LAW: release is a gift of population — any
 * faction MEMBER may release their own worker into their faction
 * (leadership is not required; the worker was theirs to give).
 * It is PERMANENT in v1: there is no road back to the household.
 *
 * GATE ORDER is part of the contract (tests pin it): module,
 * household ownership, releaser ownership, worker kind, living
 * state, prisoner, thrall, child, cover agent, releaser faction
 * membership, faction citizen cap, destination-town citizen cap.
 * The caps count citizens EXACTLY as the hire path counts them
 * (ownerType FACTION + owner id + kind CITIZEN, no state filter),
 * so a release can never push a faction or town past the number
 * a hire would have been refused at.
 */
public final class ReleaseMath {
    private ReleaseMath() {}

    /**
     * @param citizensModuleOn  modules.citizens.enabled
     * @param ownerType         the record's owner type name (PLAYER/COMPANY/FACTION/BAND)
     * @param isOwner           the record's owner id is the releaser's UUID
     * @param kind              the record's kind name (WORKER/CITIZEN)
     * @param state             the record's state name
     * @param thrall            the record is held as a thrall (warband prisoner entry)
     * @param child             the record is a child (generations age gate)
     * @param agent             the record is a planted cover agent
     * @param releaserInFaction the releaser belongs to a faction (FactionsHook)
     * @param factionCitizens   the faction's citizen count, counted as hire counts
     * @param factionCap        caps.citizens-per-faction
     * @param townsEnabled      the §36 towns system is on (town cap applies)
     * @param townCitizens      the destination town's citizen count (hire counting)
     * @param townCap           towns.citizens-per-town
     * @return a refusal code, or null when the release may proceed
     */
    public static String check(boolean citizensModuleOn, String ownerType, boolean isOwner,
                               String kind, String state, boolean thrall, boolean child, boolean agent,
                               boolean releaserInFaction, int factionCitizens, int factionCap,
                               boolean townsEnabled, int townCitizens, int townCap) {
        if (!citizensModuleOn) return "module-off";
        if (!"PLAYER".equals(ownerType)) return "not-household";
        if (!isOwner) return "not-owner";
        if (!"WORKER".equals(kind)) return "not-a-worker";
        if ("DEAD".equals(state) || "QUIT".equals(state) || "DISABLED".equals(state)) return "gone";
        if ("PRISONER".equals(state)) return "prisoner";
        if (thrall) return "thrall";
        if (child) return "child";
        if (agent) return "agent";
        if (!releaserInFaction) return "no-faction";
        if (factionCitizens >= factionCap) return "faction-cap";
        if (townsEnabled && townCitizens >= townCap) return "town-cap";
        return null;
    }
}
