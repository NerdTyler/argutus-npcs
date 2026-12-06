package com.argutus.npcs.model;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
class NpcRecordCodecTest {
    @Test void roundTrip(){
        NpcRecord r=new NpcRecord(UUID.randomUUID(), NpcKind.WORKER, NpcRole.FARMER, OwnerType.COMPANY, "acme", "Bram");
        r.setRace("DWARF"); r.setTrait("STRONG"); r.setLevel(4); r.setXp(600); r.setHomeClaim("10,20"); r.setBedRef("bed-1"); r.setWage(27.5); r.setUnpaidDays(1); r.setState(NpcState.UNPAID_WARNING);
        NpcRecord back=NpcRecord.fromMap(r.toMap());
        assertEquals(r.id(), back.id()); assertEquals(NpcKind.WORKER, back.kind()); assertEquals(NpcRole.FARMER, back.role());
        assertEquals(OwnerType.COMPANY, back.ownerType()); assertEquals("acme", back.ownerId()); assertEquals("Bram", back.name());
        assertEquals("DWARF", back.race()); assertEquals("STRONG", back.trait()); assertEquals(4, back.level()); assertEquals(600, back.xp());
        assertEquals(27.5, back.wage(), 0.001); assertEquals(1, back.unpaidDays()); assertEquals(NpcState.UNPAID_WARNING, back.state());
    }
    @Test void subraceRoundTrip(){
        NpcRecord r=new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT, OwnerType.FACTION, "f1", "Vlad");
        r.setRace("DWARF"); r.setSubrace("VAMPIRE");
        assertEquals("VAMPIRE", r.toMap().get("subrace"));
        NpcRecord back=NpcRecord.fromMap(r.toMap());
        assertEquals("DWARF", back.race()); assertEquals("VAMPIRE", back.subrace());
        r.setSubrace(null); assertEquals("", r.subrace()); // null-safe
    }
    @Test void legacyMapWithoutSubraceDefaultsEmpty(){
        NpcRecord r=new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT, OwnerType.FACTION, "f1", "Ada");
        var m=r.toMap(); m.remove("subrace");
        assertEquals("", NpcRecord.fromMap(m).subrace());
        assertEquals("", r.subrace()); // constructor default
    }
    @Test void workerRolesFlagged(){ assertTrue(NpcRole.FARMER.isWorkerRole()); assertFalse(NpcRole.BANKER.isWorkerRole()); }
    @Test void defaults(){ NpcRecord r=new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT, OwnerType.FACTION, "f1", "Ada"); assertEquals(NpcState.ACTIVE, r.state()); assertEquals(1, r.level()); }
}
