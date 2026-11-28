package com.argutus.npcs.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** §36 (1.5.0): the Town record and the citizen town assignment round-trip; pre-1.5.0 shapes default safely. */
class TownCodecTest {

    @Test void townRoundTrip() {
        Town t = new Town();
        t.id = "town-2"; t.factionId = "f1"; t.name = "New Argutus"; t.centerRef = "world;100;64;200";
        t.capital = false; t.foundedDay = 42; t.founderName = "nerdtyler"; t.dissolved = false;
        t.mayorKind = "NPC"; t.mayorId = "npc-7"; t.mayorName = "Ada"; t.mayorSinceDay = 40; t.termEndDay = 47;
        t.vacantSinceDay = -1; t.mandateCap = "VICEROY";
        t.electionOpen = true; t.electionCloseDay = 44;
        t.candidates = new java.util.ArrayList<>(List.of("P:u1", "N:npc-7"));
        t.votes = new java.util.LinkedHashMap<>(Map.of("u1", "N:npc-7"));
        Town back = Town.fromMap(t.toMap());
        assertEquals("town-2", back.id); assertEquals("f1", back.factionId); assertEquals("New Argutus", back.name);
        assertEquals("world;100;64;200", back.centerRef); assertFalse(back.capital); assertEquals(42, back.foundedDay);
        assertEquals("nerdtyler", back.founderName);
        assertEquals("NPC", back.mayorKind); assertEquals("npc-7", back.mayorId); assertEquals("Ada", back.mayorName);
        assertEquals(40, back.mayorSinceDay); assertEquals(47, back.termEndDay); assertEquals("VICEROY", back.mandateCap);
        assertTrue(back.electionOpen); assertEquals(44, back.electionCloseDay);
        assertEquals(List.of("P:u1", "N:npc-7"), back.candidates);
        assertEquals("N:npc-7", back.votes.get("u1"));
    }

    @Test void legacyTownMapDefaults() {
        Town back = Town.fromMap(new java.util.LinkedHashMap<>(Map.of("id", "f1", "faction", "f1", "name", "Capital")));
        assertEquals("NONE", back.mayorKind, "a map with no mayor keys is a vacant seat, not a crash");
        assertEquals("STEWARD", back.mandateCap);
        assertEquals(-1, back.termEndDay);
        assertTrue(back.candidates.isEmpty());
        assertTrue(back.votes.isEmpty());
    }

    @Test void citizenTownAssignmentRoundTripsAndDefaultsToCapital() {
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT, OwnerType.FACTION, "f1", "Ada");
        assertEquals("", r.townId(), "a fresh record is unassigned — blank reads as the capital");
        r.setTownId("town-2");
        assertEquals("town-2", r.toMap().get("town"));
        assertEquals("town-2", NpcRecord.fromMap(r.toMap()).townId());
        var legacy = r.toMap(); legacy.remove("town");
        assertEquals("", NpcRecord.fromMap(legacy).townId(), "pre-1.5.0 records load as capital citizens — zero loss");
    }
}
