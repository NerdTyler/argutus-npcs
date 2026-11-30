package com.argutus.npcs.logic;

import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * §67 addendum (1.5.26) — the citizen-enumeration seam behind
 * NpcManager.citizenNames(UUID): which records count as a faction's
 * LIVING citizens for name enumeration. Pure, so the parity test can
 * pin the filter (kind CITIZEN, faction-owned, not DEAD/QUIT — the
 * same liveness read Tournaments' citizensPerFaction applies).
 */
public final class CitizenRoster {
    private CitizenRoster() {}

    /** A living citizen of the faction: CITIZEN kind, FACTION-owned by it, not DEAD/QUIT. */
    public static boolean isLivingFactionCitizen(NpcRecord r, UUID factionId) {
        if (r == null || factionId == null) return false;
        if (r.kind() != NpcKind.CITIZEN) return false;
        if (r.ownerType() != OwnerType.FACTION || !factionId.toString().equals(r.ownerId())) return false;
        return r.state() != NpcState.DEAD && r.state() != NpcState.QUIT;
    }

    /** Display names of the faction's living citizens, in the records' own order. */
    public static List<String> citizenNames(Collection<NpcRecord> records, UUID factionId) {
        List<String> out = new ArrayList<>();
        if (records == null || factionId == null) return out;
        for (NpcRecord r : records) if (isLivingFactionCitizen(r, factionId)) out.add(r.name());
        return out;
    }
}
