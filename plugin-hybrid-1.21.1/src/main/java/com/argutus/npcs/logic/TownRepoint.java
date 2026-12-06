package com.argutus.npcs.logic;

import com.argutus.npcs.model.Town;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * NPCs 1.5.36 seam (a) — town factionId re-point sweep support for cross-server
 * faction merges (Factions SPEC §U1 §7.2 step 6). When a faction record retires
 * in a merge, every town pointing at the retiring id re-points to the survivor.
 * Towns, citizens and TOWN treasuries stay per-world and otherwise untouched —
 * only the factionId pointer moves. This is the seam the Factions merge
 * tooling calls; it changes no NPCs behaviour on its own.
 */
public final class TownRepoint {

    private TownRepoint() { }

    public record Result(int repointed, List<String> townIds) { }

    /** Re-point every town whose factionId equals {@code retiringId} to {@code survivorId}. */
    public static Result repoint(Collection<Town> towns, String retiringId, String survivorId) {
        if (retiringId == null || retiringId.isBlank() || survivorId == null || survivorId.isBlank()
                || retiringId.equals(survivorId)) {
            return new Result(0, List.of());
        }
        List<String> ids = new ArrayList<>();
        for (Town t : towns) {
            if (t != null && retiringId.equals(t.factionId)) {
                t.factionId = survivorId;
                ids.add(t.id);
            }
        }
        return new Result(ids.size(), ids);
    }
}
