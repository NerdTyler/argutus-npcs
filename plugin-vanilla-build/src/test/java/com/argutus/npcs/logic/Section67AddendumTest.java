package com.argutus.npcs.logic;
import com.argutus.npcs.TownManager;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.model.Town;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.List; import java.util.UUID;

/**
 * §67 addendum (1.5.26) mop-up pins:
 * — citizenNames (hook addition): the enumeration filter is the pure
 *   CitizenRoster seam — living FACTION-owned CITIZENs only.
 * — NEW-1/NEW-2: both town gates (startNextProject, designateStore)
 *   route through TownManager.canManage; the predicate itself is
 *   pinnable without a server (leader OR this town's player-mayor).
 * The Bukkit-bound call paths (commissionShip's port parse, the store
 * write itself) carry no unit seam — same as the rest of §67's
 * manager-resident gates, they are verified in code.
 */
class Section67AddendumTest {
    private static NpcRecord rec(NpcKind kind, OwnerType ot, String owner, String name, NpcState st) {
        var r = new NpcRecord(UUID.randomUUID(), kind, NpcRole.RESIDENT, ot, owner, name);
        r.setState(st);
        return r;
    }

    @Test void citizenNamesListsOnlyLivingFactionCitizens(){
        UUID f = UUID.randomUUID(), other = UUID.randomUUID();
        var records = List.of(
                rec(NpcKind.CITIZEN, OwnerType.FACTION, f.toString(), "Aldo", NpcState.ACTIVE),
                rec(NpcKind.WORKER, OwnerType.FACTION, f.toString(), "Berta", NpcState.ACTIVE),
                rec(NpcKind.CITIZEN, OwnerType.FACTION, other.toString(), "Cato", NpcState.ACTIVE),
                rec(NpcKind.CITIZEN, OwnerType.PLAYER, f.toString(), "Dora", NpcState.ACTIVE),
                rec(NpcKind.CITIZEN, OwnerType.FACTION, f.toString(), "Edda", NpcState.DEAD),
                rec(NpcKind.CITIZEN, OwnerType.FACTION, f.toString(), "Fenn", NpcState.QUIT),
                rec(NpcKind.CITIZEN, OwnerType.FACTION, f.toString(), "Gala", NpcState.IDLE));
        assertEquals(List.of("Aldo", "Gala"), CitizenRoster.citizenNames(records, f),
                "workers, foreigners, player-owned, the dead and the quit never enumerate");
    }

    @Test void citizenNamesEmptyWhenNoneOrNoFaction(){
        UUID f = UUID.randomUUID();
        assertTrue(CitizenRoster.citizenNames(List.of(), f).isEmpty());
        assertTrue(CitizenRoster.citizenNames(
                List.of(rec(NpcKind.CITIZEN, OwnerType.FACTION, f.toString(), "Aldo", NpcState.ACTIVE)), null).isEmpty(),
                "a null faction enumerates nothing");
    }

    private static FactionsHook.FactionInfo faction(UUID id, UUID leader) {
        return new FactionsHook.FactionInfo(id, "Fac", "republic", "", leader, 0, 0, false, "", 0, 0, 0, "", "", false);
    }

    @Test void canManageIsLeaderOrThisTownsPlayerMayor(){
        var towns = new TownManager(null);
        UUID fid = UUID.randomUUID(), leader = UUID.randomUUID(), mayor = UUID.randomUUID(), member = UUID.randomUUID();
        var f = faction(fid, leader);
        Town t = new Town(); t.id = UUID.randomUUID().toString(); t.factionId = fid.toString(); t.name = "Haven";
        t.mayorKind = "PLAYER"; t.mayorId = mayor.toString();
        assertTrue(towns.canManage(t, f, leader), "the faction leader manages every town");
        assertTrue(towns.canManage(t, f, mayor), "this town's mayor manages it");
        assertFalse(towns.canManage(t, f, member), "NEW-2: bare faction membership does NOT manage");
        assertFalse(towns.canManage(t, f, null), "no actor, no management");
        Town other = new Town(); other.id = UUID.randomUUID().toString(); other.factionId = fid.toString(); other.name = "Far";
        other.mayorKind = "PLAYER"; other.mayorId = UUID.randomUUID().toString();
        assertFalse(towns.canManage(other, f, mayor), "another town's mayor has no rights here");
        Town npcSeat = new Town(); npcSeat.id = UUID.randomUUID().toString(); npcSeat.factionId = fid.toString(); npcSeat.name = "Seat";
        npcSeat.mayorKind = "NPC"; npcSeat.mayorId = mayor.toString();
        assertFalse(towns.canManage(npcSeat, f, mayor), "an NPC mayor seat grants no player rights");
        assertTrue(towns.canManage(t, null, mayor), "the mayor path does not need the faction record");
    }
}
