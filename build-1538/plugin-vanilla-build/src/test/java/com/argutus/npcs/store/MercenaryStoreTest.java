package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 4 (SPEC §29): mercenaries.yml codec round-trips — bands, contracts, members, employers, offers, Crown ledger. */
class MercenaryStoreTest {

    @Test void bandCodecRoundTrips() {
        var b = new MercenaryStore.BandRec();
        b.id = "B-1"; b.name = "The Iron Spears"; b.epithet = "the Unbroken"; b.kind = "PLAYER_FOUNDED";
        b.captainKey = "PLAYER:abc"; b.captainName = "Tyler"; b.roster.addAll(List.of("c1", "c2"));
        b.ranks.put("c1", "SERGEANT"); b.battles.put("c1", 4); b.deserters.add("c2");
        b.musterWorld = "world"; b.musterX = 10; b.musterY = 64; b.musterZ = -20;
        b.purse = 123.5; b.state = "ON_CONTRACT"; b.taken = 3; b.honored = 2; b.casualties = 1;
        b.deposeVotes.put("PLAYER:x", true); b.log.add("day 1: founded");
        var back = MercenaryStore.BandRec.fromMap(b.toMap());
        assertEquals(b.id, back.id); assertEquals(b.name, back.name); assertEquals(b.epithet, back.epithet);
        assertEquals(b.captainKey, back.captainKey); assertEquals(b.roster, back.roster);
        assertEquals("SERGEANT", back.ranks.get("c1")); assertEquals(4, back.battles.get("c1"));
        assertEquals(List.of("c2"), back.deserters);
        assertEquals(123.5, back.purse, 0.001); assertEquals(3, back.taken); assertEquals(2, back.honored);
        assertEquals(Boolean.TRUE, back.deposeVotes.get("PLAYER:x")); assertEquals(b.log, back.log);
    }

    @Test void contractCodecRoundTripsAndLiveness() {
        var c = new MercenaryStore.ContractRec();
        c.id = "MC-1"; c.bandId = "B-1"; c.type = "FIELD_SERVICE"; c.hirerKind = "FACTION"; c.hirerId = "f1";
        c.target = "enemy-uuid"; c.roe = "CAPTURE_PREFERRED"; c.termDays = 7; c.startDay = 10;
        c.dailyWage = 88.5; c.state = "WARNING"; c.missedDays = 1; c.partyState = "TRAVELING"; c.travelDaysLeft = 2;
        assertTrue(c.live());
        assertEquals(17, c.endDay());
        var back = MercenaryStore.ContractRec.fromMap(c.toMap());
        assertEquals(c.id, back.id); assertEquals(c.type, back.type); assertEquals(c.target, back.target);
        assertEquals(88.5, back.dailyWage, 0.001); assertEquals("WARNING", back.state); assertEquals(2, back.travelDaysLeft);
        back.state = "VOID"; assertFalse(back.live());
    }

    @Test void memberEmployerOfferCodecsRoundTrip() {
        var m = new MercenaryStore.MemberRec();
        m.player = "p1"; m.name = "Dev"; m.bandId = "B-1"; m.standing = 42.5; m.rank = "CORPORAL";
        m.callsAnswered = 3; m.callsMissed = 1; m.breachRecords = 2; m.callContract = "MC-9";
        var mb = MercenaryStore.MemberRec.fromMap(m.toMap());
        assertEquals(42.5, mb.standing, 0.001); assertEquals(3, mb.callsAnswered); assertEquals("MC-9", mb.callContract);

        var e = new MercenaryStore.EmployerRec();
        e.key = "FACTION:f1"; e.name = "Argutus"; e.reputation = 25; e.defaults = 1;
        e.debts.add("B-1|200.0|12|VOID wages");
        var eb = MercenaryStore.EmployerRec.fromMap(e.toMap());
        assertEquals(25, eb.reputation, 0.001); assertEquals(200, eb.totalDebt(), 0.001);

        var o = new MercenaryStore.OfferRec();
        o.id = "MO-1"; o.bandId = "B-1"; o.hirerName = "Argutus"; o.type = "ESCORT"; o.termDays = 4; o.dailyWage = 50;
        var ob = MercenaryStore.OfferRec.fromMap(o.toMap());
        assertEquals("MO-1", ob.id); assertEquals(50, ob.dailyWage, 0.001); assertEquals("PENDING", ob.state);
    }

    @Test void storeFileRoundTrips() throws Exception {
        File dir = Files.createTempDirectory("merc-store").toFile();
        var store = new MercenaryStore(dir);
        var b = new MercenaryStore.BandRec();
        b.id = store.nextBandId(); b.name = "The Red Wolves"; b.captainKey = "NPC:c9"; b.roster.add("c9");
        store.bands.put(b.id, b);
        var c = new MercenaryStore.ContractRec();
        c.id = store.nextContractId(); c.bandId = b.id; c.hirerKind = "PLAYER"; c.hirerId = "p1";
        store.contracts.put(c.id, c);
        var fid = java.util.UUID.randomUUID();
        store.crownLedger.add(fid + "|0.25|3|merc casualty");
        store.save();

        var loaded = new MercenaryStore(dir);
        loaded.load();
        assertEquals(1, loaded.bands.size());
        assertEquals("The Red Wolves", loaded.band(b.id).name);
        assertEquals(c.id, loaded.liveContractOf(b.id).id);
        assertEquals(1, loaded.totalBandPopulation());
        assertEquals(0.25, loaded.crownOwed(fid), 0.001);
        assertEquals(0, loaded.crownOwed(java.util.UUID.randomUUID()), 0.001, "no match, no debt");
        assertEquals(1, loaded.crownLedger.size());
        assertEquals("B-2", loaded.nextBandId(), "sequences survive the round-trip");
        Map<String, Object> ignored = Map.of();
        assertNotNull(ignored);
    }
}
