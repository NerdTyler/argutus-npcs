package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * §67 addendum 5 (1.5.30, GUI-flow L-2) — roster clicks resolve by
 * RECORD IDENTITY, never display name. The pin that matters: two
 * citizens may share one display name; the clicked row's id must
 * resolve to THAT row, not the first name match.
 */
class ClickIdentityTest {

    @Test
    void loreRoundTripsTheRecordId() {
        UUID id = UUID.randomUUID();
        assertEquals(id, ClickIdentity.parseId(List.of("§7Worker · MINER", ClickIdentity.npcLore(id)),
                ClickIdentity.NPC_PREFIX));
    }

    @Test
    void duplicateNamesResolveToTheClickedRow() {
        // Two citizens, one display name ("Aldric"), two records.
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        List<UUID> rows = List.of(first, second);
        // Clicking the SECOND Aldric's row resolves the second record —
        // a name match would have returned index 0 and endangered him.
        assertEquals(1, ClickIdentity.resolveIndex(rows, second));
        assertEquals(0, ClickIdentity.resolveIndex(rows, first));
    }

    @Test
    void unknownOrMissingIdResolvesNowhere() {
        UUID id = UUID.randomUUID();
        assertEquals(-1, ClickIdentity.resolveIndex(List.of(id), UUID.randomUUID()));
        assertEquals(-1, ClickIdentity.resolveIndex(List.of(id), null));
        assertEquals(-1, ClickIdentity.resolveIndex(null, id));
        assertNull(ClickIdentity.parseId(List.of("§7no id here"), ClickIdentity.NPC_PREFIX));
        assertNull(ClickIdentity.parseId(null, ClickIdentity.NPC_PREFIX));
        assertNull(ClickIdentity.parseId(List.of("§8npc:not-a-uuid"), ClickIdentity.NPC_PREFIX));
    }

    @Test
    void marryPickerPrefixParsesToo() {
        UUID id = UUID.randomUUID();
        assertEquals(id, ClickIdentity.parseId(List.of("§7Human · FARMER", "§fid:" + id),
                ClickIdentity.ID_PREFIX));
    }
}
