package com.argutus.npcs.logic;

import com.argutus.npcs.model.OwnerType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §85/§86 (1.5.47) — the roster owner line, the band grouping and
 * the Company Staff facts. The pins that matter: bands sort in the
 * order Tyler reads them (his own, company, faction, the rest);
 * the sort is stable within a band; every owner class renders its
 * line with AND without a resolved name (a down hook degrades to
 * the class line, never to a missing line); staff membership is
 * exactly the viewer's companies' employees.
 */
class RosterOwnerMathTest {

    /** A tagged row for grouping tests: the tag keeps same-band rows distinguishable. */
    private record Row(OwnerType type, String tag) {}

    // ------------------------------------------------------------ bands

    @Test
    void bandOrderIsPlayerCompanyFactionRest() {
        assertEquals(0, RosterOwnerMath.bandOf(OwnerType.PLAYER));
        assertEquals(1, RosterOwnerMath.bandOf(OwnerType.COMPANY));
        assertEquals(2, RosterOwnerMath.bandOf(OwnerType.FACTION));
        assertEquals(3, RosterOwnerMath.bandOf(OwnerType.BAND));
        assertEquals(3, RosterOwnerMath.bandOf(null));
    }

    @Test
    void groupedSortsIntoBands() {
        List<Row> in = List.of(
                new Row(OwnerType.FACTION, "f1"),
                new Row(OwnerType.BAND, "b1"),
                new Row(OwnerType.COMPANY, "c1"),
                new Row(OwnerType.PLAYER, "p1"),
                new Row(OwnerType.FACTION, "f2"));
        List<Row> out = RosterOwnerMath.grouped(in, Row::type);
        assertEquals(List.of("p1", "c1", "f1", "f2", "b1"), out.stream().map(Row::tag).toList());
    }

    @Test
    void groupedIsStableWithinABand() {
        // Interleaved same-band rows keep their input order exactly —
        // pagination cuts the grouped list, so a reshuffle inside a
        // band would move people between pages for no reason.
        List<Row> in = List.of(
                new Row(OwnerType.COMPANY, "c1"),
                new Row(OwnerType.PLAYER, "p1"),
                new Row(OwnerType.COMPANY, "c2"),
                new Row(OwnerType.PLAYER, "p2"),
                new Row(OwnerType.COMPANY, "c3"));
        List<Row> out = RosterOwnerMath.grouped(in, Row::type);
        assertEquals(List.of("p1", "p2", "c1", "c2", "c3"), out.stream().map(Row::tag).toList());
        // The input list is not mutated — the caller keeps its order.
        assertEquals("c1", in.get(0).tag());
    }

    @Test
    void groupedHandlesEmptyAndNullTypedRows() {
        assertEquals(List.of(), RosterOwnerMath.grouped(List.<Row>of(), Row::type));
        List<Row> in = List.of(new Row(null, "n1"), new Row(OwnerType.PLAYER, "p1"));
        assertEquals(List.of("p1", "n1"), RosterOwnerMath.grouped(in, Row::type).stream().map(Row::tag).toList());
    }

    // --------------------------------------------------------- owner line

    @Test
    void ownerLineForEveryClassWithNames() {
        assertEquals("§aYours personally", RosterOwnerMath.ownerLine(OwnerType.PLAYER, null));
        assertEquals("§aYours personally", RosterOwnerMath.ownerLine(OwnerType.PLAYER, "Ignored"));
        assertEquals("§6Company: MecCorp", RosterOwnerMath.ownerLine(OwnerType.COMPANY, "MecCorp"));
        assertEquals("§bFaction: Argutus", RosterOwnerMath.ownerLine(OwnerType.FACTION, "Argutus"));
        assertEquals("§7BAND", RosterOwnerMath.ownerLine(OwnerType.BAND, "The Ninth"));
    }

    @Test
    void ownerLineFallsBackToTheClassWhenTheHookCannotNameIt() {
        // Hook down or the company/faction unresolvable: the line is
        // still rendered, carrying the owner class instead of a name.
        assertEquals("§6Company employee", RosterOwnerMath.ownerLine(OwnerType.COMPANY, null));
        assertEquals("§6Company employee", RosterOwnerMath.ownerLine(OwnerType.COMPANY, "  "));
        assertEquals("§bFaction citizen", RosterOwnerMath.ownerLine(OwnerType.FACTION, null));
        assertEquals("§bFaction citizen", RosterOwnerMath.ownerLine(OwnerType.FACTION, ""));
        assertEquals("§7UNKNOWN", RosterOwnerMath.ownerLine(null, null));
    }

    // ------------------------------------------------------------- staff

    @Test
    void staffIsExactlyTheViewersCompaniesEmployees() {
        Set<String> mine = Set.of("co-1", "co-2");
        assertTrue(RosterOwnerMath.isStaff(OwnerType.COMPANY, "co-1", mine));
        assertTrue(RosterOwnerMath.isStaff(OwnerType.COMPANY, "co-2", mine));
        // Another CEO's company is not this viewer's staff window.
        assertFalse(RosterOwnerMath.isStaff(OwnerType.COMPANY, "co-9", mine));
        // His faction's citizens and his own household are not company staff.
        assertFalse(RosterOwnerMath.isStaff(OwnerType.FACTION, "co-1", mine));
        assertFalse(RosterOwnerMath.isStaff(OwnerType.PLAYER, "co-1", mine));
        assertFalse(RosterOwnerMath.isStaff(OwnerType.BAND, "co-1", mine));
        // Degenerate facts refuse, never throw.
        assertFalse(RosterOwnerMath.isStaff(OwnerType.COMPANY, null, mine));
        assertFalse(RosterOwnerMath.isStaff(OwnerType.COMPANY, "co-1", null));
        assertFalse(RosterOwnerMath.isStaff(null, "co-1", mine));
    }

    @Test
    void zoneLineBothBranches() {
        assertEquals("§7Zone: set — near 120,64,-45", RosterOwnerMath.zoneLine("world;120;64;-45"));
        assertEquals("§7Zone: not set (works at anchor)", RosterOwnerMath.zoneLine(""));
        assertEquals("§7Zone: not set (works at anchor)", RosterOwnerMath.zoneLine(null));
        // A malformed ref reads as unset — the line states facts, never crashes.
        assertEquals("§7Zone: not set (works at anchor)", RosterOwnerMath.zoneLine("not-a-ref"));
        assertEquals("§7Zone: not set (works at anchor)", RosterOwnerMath.zoneLine("world;x;y;z"));
    }

    @Test
    void workLineCarriesRoleAndState() {
        assertEquals("§7Work: FARMER · ACTIVE", RosterOwnerMath.workLine("FARMER", "ACTIVE"));
        assertEquals("§7Work: GUARD · UNPAID_WARNING", RosterOwnerMath.workLine("GUARD", "UNPAID_WARNING"));
    }
}
