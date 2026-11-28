package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 2 store codecs: membership book, ballots, politics/ideology fields on the faction entry. */
class PoliticsStoreTest {

    @Test void memberEntryRoundTrip() {
        var e = new NpcFactionStore.MemberEntry();
        e.factionId = "f1"; e.player = "p1"; e.playerName = "Tyler"; e.rank = "OFFICER";
        e.joinedDay = 3; e.lastActiveDay = 9; e.taxesPaid = 123.5; e.lastContributionReading = 200;
        e.contractsCompleted = 2; e.materialsSupplied = 40; e.caravanRuns = 1; e.defenseActions = 3;
        e.insiderDread = 2;
        var back = NpcFactionStore.MemberEntry.fromMap(e.toMap());
        assertEquals("OFFICER", back.rank);
        assertEquals(123.5, back.taxesPaid, 1e-9);
        assertEquals(2, back.contractsCompleted);
        assertEquals(40, back.materialsSupplied);
        assertEquals(2, back.insiderDread);
        assertFalse(back.expelled);
    }

    @Test void ballotEntryRoundTripAndDirectorHandsOff() {
        var b = new NpcFactionStore.BallotEntry();
        b.id = "abc12345"; b.factionId = "f1"; b.kind = "EXPULSION"; b.question = "Expel X?";
        b.options = List.of("EXPEL", "KEEP"); b.openedDay = 5; b.closesAtMillis = 999L; b.subject = "p9";
        b.citizenBlocs.put("EXPEL", 7); b.citizenBlocs.put("KEEP", 3);
        // A fresh ballot has NO player ballots — the Director administers, it never pre-fills (§25.10).
        assertTrue(b.playerBallots.isEmpty());
        b.playerBallots.put("p1", "KEEP");
        var back = NpcFactionStore.BallotEntry.fromMap(b.toMap());
        assertEquals("EXPULSION", back.kind);
        assertEquals(7, (int) back.citizenBlocs.get("EXPEL"));
        assertEquals("KEEP", back.playerBallots.get("p1"));
        assertEquals("p9", back.subject);
        assertTrue(back.open);
    }

    @Test void factionEntryPoliticsFieldsRoundTrip() {
        var e = new NpcFactionStore.FactionEntry();
        e.factionId = "f1"; e.name = "Test"; e.governmentId = "republic";
        e.persona = "MISER"; e.leaderName = "Bram"; e.lastLeadershipDay = 12;
        e.graduatedDay = 20; e.leaderPlayer = "p1"; e.leaderLastActiveDay = 21;
        e.founderMemorial = "Bram founded it.";
        e.supportFunding = 500; e.supportFunder = "f9"; e.splitMeter = 0.4;
        e.civilWarWith = "f2"; e.warExhaustion = 0.3;
        e.alliances.add("f3|STANDARD|10|42");
        e.sympathy.put("republic", 70.0); e.sympathy.put("collective", 30.0);
        e.campaigns.add("f9|collective|BORDER|25|11");
        e.censorship = true; e.counterPropagandaPerDay = 15;
        var back = NpcFactionStore.FactionEntry.fromMap(e.toMap());
        assertEquals("MISER", back.persona);
        assertEquals("Bram", back.leaderName);
        assertEquals(20, back.graduatedDay);
        assertEquals("p1", back.leaderPlayer);
        assertEquals(500, back.supportFunding, 1e-9);
        assertEquals(0.4, back.splitMeter, 1e-9);
        assertEquals("f2", back.civilWarWith);
        assertEquals(1, back.alliances.size());
        assertEquals(30.0, back.sympathy.get("collective"), 1e-9);
        assertEquals(1, back.campaigns.size());
        assertTrue(back.censorship);
        assertEquals(15, back.counterPropagandaPerDay, 1e-9);
        // Codec tolerates a wave-1 map (missing keys default cleanly).
        var legacy = NpcFactionStore.FactionEntry.fromMap(Map.of("faction", "old", "government", "monarchy"));
        assertEquals("", legacy.persona);
        assertTrue(legacy.sympathy.isEmpty());
        assertEquals(-1, legacy.graduatedDay);
    }
}
