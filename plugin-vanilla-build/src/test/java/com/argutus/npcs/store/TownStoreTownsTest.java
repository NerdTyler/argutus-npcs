package com.argutus.npcs.store;

import com.argutus.npcs.model.Town;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §36 migration safety at the load path: a pre-1.5.0 town.yml (stores,
 * projects, roads — NO "towns"/"parties" keys) loads with every byte
 * of the old state intact and empty town/party lists, so capital
 * synthesis (TownManager.migrate) starts from a clean slate; and the
 * new state round-trips through a real save/load.
 */
class TownStoreTownsTest {

    @Test void legacyFileWithoutTownsKeyLoadsClean(@TempDir Path dir) throws Exception {
        File folder = dir.toFile();
        YamlConfiguration y = new YamlConfiguration();
        y.set("day-index", 12L);
        y.set("stores", List.of(Map.of("owner", "FACTION:f1", "material", "world;1;2;3", "food", "world;4;5;6", "plot", "world;7;8;9")));
        y.set("projects", List.of(Map.of("faction", "f1", "template", "HOUSE", "state", "DONE")));
        y.set("roads", List.of(Map.of("faction", "f1", "built", 40)));
        y.save(new File(folder, "town.yml"));

        TownStore store = new TownStore(folder);
        store.load();
        assertTrue(store.towns.isEmpty(), "no towns key -> no towns; synthesis happens in the manager, not the codec");
        assertTrue(store.parties.isEmpty());
        assertEquals(12L, store.dayIndex);
        var s = store.storeFor("FACTION:f1");
        assertEquals("world;1;2;3", s.get("material"), "the capital's chests survive untouched — they ARE the capital's store");
        assertEquals("world;7;8;9", s.get("plot"));
        assertEquals(1, store.projects.size());
        assertEquals(1, store.roads.size());
    }

    @Test void townsAndPartiesRoundTrip(@TempDir Path dir) throws Exception {
        File folder = dir.toFile();
        TownStore store = new TownStore(folder);
        Town cap = new Town();
        cap.id = "f1"; cap.factionId = "f1"; cap.name = "Argutus"; cap.capital = true; cap.mayorKind = "LEADER";
        Town t2 = new Town();
        t2.id = "t2"; t2.factionId = "f1"; t2.name = "New Argutus"; t2.centerRef = "world;500;64;500";
        t2.mayorKind = "NPC"; t2.mayorId = "npc-7"; t2.mayorName = "Ada";
        store.towns.add(t2);
        store.towns.add(cap);
        store.parties.add(new java.util.LinkedHashMap<>(Map.of(
                "id", "p1", "faction", "f1", "from-town", "f1", "site", "world;900;64;900",
                "name", "Far Town", "members", List.of("npc-1"), "guards", List.of("npc-2", "npc-3"),
                "depart-day", 10L, "arrive-day", 19L, "founder", "nerdtyler")));
        store.save();

        TownStore back = new TownStore(folder);
        back.load();
        assertEquals(2, back.towns.size());
        assertEquals("f1", back.capitalOf("f1").id, "the capital is found first regardless of file order");
        assertEquals("t2", back.townsOf("f1").get(1).id, "capital sorts first, then the rest");
        assertEquals("Ada", back.townById("t2").mayorName);
        assertEquals(1, back.parties.size());
        assertEquals(19L, ((Number) back.parties.get(0).get("arrive-day")).longValue());
        assertEquals(List.of("npc-2", "npc-3"), back.parties.get(0).get("guards"));
    }

    @Test void dissolvedTownsHideFromTownsOfButStayOnDisk(@TempDir Path dir) throws Exception {
        File folder = dir.toFile();
        TownStore store = new TownStore(folder);
        Town cap = new Town();
        cap.id = "f1"; cap.factionId = "f1"; cap.name = "Argutus"; cap.capital = true;
        Town gone = new Town();
        gone.id = "t9"; gone.factionId = "f1"; gone.name = "Gone"; gone.dissolved = true;
        store.towns.add(cap); store.towns.add(gone);
        store.save();
        TownStore back = new TownStore(folder);
        back.load();
        assertEquals(1, back.townsOf("f1").size(), "dissolved towns are history, not destinations");
        assertEquals(2, back.towns.size(), "the record itself is kept (Annals-grade history)");
    }

    @Test void memberEntryTownRoundTrips() {
        var e = new NpcFactionStore.MemberEntry();
        e.factionId = "f1"; e.player = "u1"; e.playerName = "nerdtyler";
        assertEquals("", e.townId, "default: capital");
        e.townId = "t2";
        var back = NpcFactionStore.MemberEntry.fromMap(e.toMap());
        assertEquals("t2", back.townId);
        var legacy = e.toMap(); legacy.remove("town");
        assertEquals("", NpcFactionStore.MemberEntry.fromMap(legacy).townId, "pre-1.5.0 member entries default to the capital");
    }
}
