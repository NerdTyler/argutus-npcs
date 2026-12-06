package com.argutus.npcs.logic;

import java.util.List;
import java.util.UUID;

/**
 * §67 addendum 5 (1.5.30, GUI-flow L-2/S-5) — GUI rows carry the
 * record's identity in lore, and clicks resolve by that identity,
 * never by display name. Citizen names come from a name pool and
 * are NOT unique: a name-matched click opens the first record with
 * that name, and the detail screen behind it fires, releases and
 * marries — so with two same-named citizens the player could act
 * on the wrong person without any way to tell. Pure functions so
 * the flow tests can pin the resolution.
 */
public final class ClickIdentity {
    private ClickIdentity() {}

    /** The roster's id-lore prefix (NpcHub roster + TownHub citizens). */
    public static final String NPC_PREFIX = "§8npc:";

    /** The id-lore prefix the family panels use (Marry picker). */
    public static final String ID_PREFIX = "§fid:";

    /** The lore line a roster row carries for a record. */
    public static String npcLore(UUID id) { return NPC_PREFIX + id; }

    /** The record id a clicked row carries under {@code prefix}, or null. */
    public static UUID parseId(List<String> lore, String prefix) {
        if (lore == null || prefix == null) return null;
        for (String line : lore) {
            if (line != null && line.startsWith(prefix)) {
                try { return UUID.fromString(line.substring(prefix.length()).trim()); }
                catch (IllegalArgumentException e) { return null; }
            }
        }
        return null;
    }

    /**
     * The index of the row whose id was clicked, or -1. Resolution
     * is by identity alone: two rows may share a display name, but
     * never an id, so the clicked row is the acted-on row.
     */
    public static int resolveIndex(List<UUID> rowIds, UUID clickedId) {
        if (rowIds == null || clickedId == null) return -1;
        for (int i = 0; i < rowIds.size(); i++) if (clickedId.equals(rowIds.get(i))) return i;
        return -1;
    }
}
