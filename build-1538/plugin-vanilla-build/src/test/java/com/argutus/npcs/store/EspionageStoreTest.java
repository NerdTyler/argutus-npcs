package com.argutus.npcs.store;

import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.OwnerType;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 3 (SPEC §25.11): report codec round-trip, handler-only reads, cover-state codec on the citizen record, pruning. */
class EspionageStoreTest {

    @Test void reportRoundTrip() {
        EspionageStore.ReportEntry e = new EspionageStore.ReportEntry();
        e.id = "R-7"; e.handler = "h-1"; e.target = "t-1"; e.agentId = "a-1"; e.agentName = "Sera";
        e.access = "WORKER"; e.topic = "TREASURY"; e.detail = "banded";
        e.bandLow = 700; e.bandHigh = 1300; e.width = 300; e.day = 42; e.falseReport = true;
        var back = EspionageStore.ReportEntry.fromMap(e.toMap());
        assertEquals("R-7", back.id); assertEquals("h-1", back.handler); assertEquals("t-1", back.target);
        assertEquals("WORKER", back.access); assertEquals("TREASURY", back.topic);
        assertEquals(700, back.bandLow, 0.001); assertEquals(1300, back.bandHigh, 0.001);
        assertEquals(300, back.width, 0.001); assertEquals(42, back.day); assertTrue(back.falseReport);
    }

    @Test void reportsAreHandlerOnlyAndPruneByAge() {
        EspionageStore s = new EspionageStore(new java.io.File("/tmp"));
        for (int i = 0; i < 3; i++) {
            EspionageStore.ReportEntry e = new EspionageStore.ReportEntry();
            e.id = "R-" + i; e.handler = i == 2 ? "other" : "mine"; e.day = i;
            s.reports.add(e);
        }
        assertEquals(2, s.reportsFor("mine").size());   // the other handler's reports are never in this read
        assertEquals(1, s.reportsFor("other").size());
        assertTrue(s.reportsFor("stranger").isEmpty());
        s.prune(100, 30);                                // everything older than 30 days goes
        assertTrue(s.reports.isEmpty());
    }

    @Test void coverStateRidesTheCitizenRecord() {
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT,
                OwnerType.FACTION, "target-faction", "Sera");
        assertFalse(r.isAgent());
        r.setCoverHandler("handler-faction"); r.setCoverTarget("target-faction");
        r.setCoverMission("BOOST"); r.setCoverPlantedDay(12); r.setCoverDays(9); r.setCoverTurned(true);
        assertTrue(r.isAgent());
        var back = NpcRecord.fromMap(r.toMap());
        assertTrue(back.isAgent());
        assertEquals("handler-faction", back.coverHandler());
        assertEquals("target-faction", back.coverTarget());
        assertEquals("BOOST", back.coverMission());
        assertEquals(12, back.coverPlantedDay());
        assertEquals(9, back.coverDays());
        assertTrue(back.coverTurned());
        // A record with no cover keys (pre-wave save) loads clean.
        var bare = new java.util.LinkedHashMap<String, Object>(r.toMap());
        bare.remove("cover-handler"); bare.remove("cover-target"); bare.remove("cover-mission");
        bare.remove("cover-planted-day"); bare.remove("cover-days"); bare.remove("cover-turned");
        assertFalse(NpcRecord.fromMap(bare).isAgent());
    }
}
