package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * §87 (1.5.49) — store designation targets: WHICH owner stores a
 * designation writes, and how the confirmation names them. Pure, so
 * the audit-B2 fix is pinned by test instead of by reading two GUI
 * surfaces and hoping they agree.
 *
 * The bug (audit §2.2 B2, fix-list #4): every food/material READ in
 * the daily economy resolves per RECORD owner — drawFood and the
 * §82 wage-day precompute read storeFor(ownerKeyOf(record)), the
 * baker and the worker output chest read the same owner store — so
 * a PLAYER-owned worker eats from the PLAYER store and a FACTION
 * citizen from the FACTION store. But /npc store and the hub Stores
 * panel resolved the write by the DESIGNATOR's faction membership
 * (faction if in one, else player): a faction member with personal
 * workers designated the FACTION's chest, faithfully, forever —
 * while his own workers drew from his never-designated PLAYER store
 * and failed the food half of every 04:00 beat.
 *
 * The fix for the two CHEST fields (material, food): a designation
 * writes EVERY owner store the designator feeds through this
 * surface — his own PLAYER store always, plus his FACTION store
 * when he has one. The faction write is byte-for-byte the write the
 * old code made, so faction/company behaviour is unchanged; the
 * PLAYER write is the one the readers always expected. The
 * confirmation NAMES the stores set, so the trap can never again
 * hide behind a bare "Designated."
 *
 * The single-store fields (plot, prison, cancelMode) are NOT part
 * of the bug: their readers resolve exactly faction-if-in-faction
 * (faction projects read the faction plot/cancelMode; a prisoner's
 * holder key is that same ternary), so their resolution is pinned
 * here unchanged — only their confirmations learn to name the store.
 */
public final class StoreDesignation {
    private StoreDesignation() {}

    /**
     * The owner-store keys a material/food chest designation writes:
     * the designator's own PLAYER store first, then his FACTION
     * store when he has one. Never empty, never duplicated.
     */
    public static List<String> chestTargets(String playerKey, String factionKey) {
        List<String> out = new ArrayList<>(2);
        if (playerKey != null && !playerKey.isBlank()) out.add(playerKey);
        if (factionKey != null && !factionKey.isBlank() && !out.contains(factionKey)) out.add(factionKey);
        return out;
    }

    /**
     * The one store a plot/prison/cancelMode designation writes —
     * the pre-§87 resolution (faction when in a faction, else the
     * player's own), which is exactly what those fields' readers use.
     */
    public static String singleTarget(String playerKey, String factionKey) {
        return factionKey != null && !factionKey.isBlank() ? factionKey : playerKey;
    }

    /**
     * The confirmation's name for a chest designation: "YOUR food
     * chest" for a solo player, "YOUR food chest and your FACTION's
     * food chest" when the write also landed in the faction store.
     * The field word is the store field itself ("food" / "material").
     */
    public static String chestName(String field, boolean factionIncluded) {
        return factionIncluded
                ? "YOUR " + field + " chest and your FACTION's " + field + " chest"
                : "YOUR " + field + " chest";
    }

    /** Possessive naming the single store a plot/prison/cancelMode write set. */
    public static String possessive(boolean faction) {
        return faction ? "your FACTION's" : "YOUR";
    }
}
