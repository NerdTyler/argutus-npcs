package com.argutus.npcs.logic;

import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.OwnerType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** §36 (1.5.0) multiple towns: government mapping, founding gates, mayor power gates, seniority, migration choice. */
class TownMathTest {

    // ---- government -> selection mode: ALL eleven Factions ids, none unmapped ----

    @Test void allElevenGovernmentsMapped() {
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("fascist"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("monarchy"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("junta"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("feudal"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("theocracy"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("warband"));
        assertEquals(TownMath.SelectionMode.ELECTION, TownMath.selectionModeFor("republic"));
        assertEquals(TownMath.SelectionMode.ELECTION, TownMath.selectionModeFor("collective"));
        assertEquals(TownMath.SelectionMode.ELECTION, TownMath.selectionModeFor("oligarchy"));
        assertEquals(TownMath.SelectionMode.SCOREBOARD, TownMath.selectionModeFor("technocracy"));
        assertEquals(TownMath.SelectionMode.NONE, TownMath.selectionModeFor("anarchist"));
    }

    @Test void mappingIsCaseInsensitiveAndDefaultsSafely() {
        assertEquals(TownMath.SelectionMode.ELECTION, TownMath.selectionModeFor("REPUBLIC"));
        assertEquals(TownMath.SelectionMode.NONE, TownMath.selectionModeFor("Anarchist"));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor(null));
        assertEquals(TownMath.SelectionMode.APPOINTMENT, TownMath.selectionModeFor("some-future-government"));
    }

    // ---- town caps by capital tier ----

    @Test void townCapFollowsCapitalTier() {
        assertEquals(1, TownMath.townCapFor(PopulationTiers.Tier.NONE, 1, 2, 3));
        assertEquals(1, TownMath.townCapFor(PopulationTiers.Tier.HAMLET, 1, 2, 3));
        assertEquals(2, TownMath.townCapFor(PopulationTiers.Tier.TOWN, 1, 2, 3));
        assertEquals(3, TownMath.townCapFor(PopulationTiers.Tier.CITY, 1, 2, 3));
        assertEquals(1, TownMath.townCapFor(null, 1, 2, 3));
        assertEquals(5, TownMath.townCapFor(PopulationTiers.Tier.CITY, 1, 2, 5), "config table is honoured");
        assertEquals(1, TownMath.townCapFor(PopulationTiers.Tier.CITY, 0, 0, 0), "a cap never drops below the capital itself");
    }

    // ---- founding gates, in order ----

    private TownMath.FoundingFacts facts(boolean enabled, boolean owned, int towns, int cap,
                                         double dist, double minDist, double treasury, double cost) {
        return new TownMath.FoundingFacts(enabled, owned, towns, cap, dist, minDist, treasury, cost);
    }

    @Test void foundingGatesInOrder() {
        assertEquals(TownMath.FoundingBlock.OK, TownMath.foundingBlock(facts(true, true, 1, 2, 150, 100, 900, 500)));
        assertEquals(TownMath.FoundingBlock.DISABLED, TownMath.foundingBlock(facts(false, false, 9, 1, 0, 100, 0, 500)),
                "disabled beats every other gate");
        assertEquals(TownMath.FoundingBlock.CLAIM_NOT_OWNED, TownMath.foundingBlock(facts(true, false, 9, 1, 0, 100, 0, 500)),
                "an unowned center is refused before the cap is even read");
        assertEquals(TownMath.FoundingBlock.AT_CAP, TownMath.foundingBlock(facts(true, true, 2, 2, 0, 100, 0, 500)));
        assertEquals(TownMath.FoundingBlock.TOO_CLOSE, TownMath.foundingBlock(facts(true, true, 1, 2, 99.9, 100, 0, 500)));
        assertEquals(TownMath.FoundingBlock.CANNOT_AFFORD, TownMath.foundingBlock(facts(true, true, 1, 2, 100, 100, 499, 500)));
        assertEquals(TownMath.FoundingBlock.OK, TownMath.foundingBlock(facts(true, true, 1, 2, 100, 100, 500, 500)),
                "exactly at the distance and exactly at the price both pass");
    }

    // ---- mayor power gates ----

    @Test void mayorPowerGates() {
        var build = FactionDirectorMath.Action.QUEUE_BUILDING;
        assertTrue(TownMath.mayorActionAllowed(true, false, build, 100, 0, 250));
        assertFalse(TownMath.mayorActionAllowed(false, false, build, 0, 0, 250), "cross-town is refused");
        assertFalse(TownMath.mayorActionAllowed(true, true, build, 0, 0, 250), "the capital seat is the leader's, not a mayor's");
        assertFalse(TownMath.mayorActionAllowed(true, false, FactionDirectorMath.Action.DECLARE_WAR, 0, 0, 250),
                "the NEVER list binds mayors unchanged");
        assertFalse(TownMath.mayorActionAllowed(true, false, FactionDirectorMath.Action.NATIONALIZE, 0, 0, 250));
        assertFalse(TownMath.mayorActionAllowed(true, false, FactionDirectorMath.Action.CHANGE_GOVERNMENT, 0, 0, 250));
        assertFalse(TownMath.mayorActionAllowed(true, false, FactionDirectorMath.Action.DISMISS_NPC, 0, 0, 250));
        assertFalse(TownMath.mayorActionAllowed(true, false, build, 251, 0, 250), "a single action over the cap is refused");
        assertFalse(TownMath.mayorActionAllowed(true, false, build, 100, 200, 250), "the day's spend counts against the cap");
        assertTrue(TownMath.mayorActionAllowed(true, false, build, 50, 200, 250), "exactly at the cap passes");
        assertFalse(TownMath.mayorActionAllowed(true, false, build, -1, 0, 250), "negative cost is nonsense, refused");
    }

    // ---- seniority / merit table ----

    private NpcRecord citizen(String name, int level, int age, long createdDay) {
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.RESIDENT, OwnerType.FACTION, "f1", name);
        r.setLevel(level);
        r.setAgeDays(age);
        r.setCreatedDay(createdDay);
        return r;
    }

    @Test void seniorityOrdersLevelAgeTenureName() {
        var junior = citizen("Zed", 1, 20, 1);
        var senior = citizen("Ada", 5, 20, 9);
        assertSame(senior, TownMath.pickSenior(List.of(junior, senior)), "level outranks tenure");
        var older = citizen("Bob", 5, 40, 9);
        assertSame(older, TownMath.pickSenior(List.of(senior, older)), "age breaks a level tie");
        var earlier = citizen("Cid", 5, 40, 2);
        assertSame(earlier, TownMath.pickSenior(List.of(older, earlier)), "earlier created-day breaks an age tie");
        var alpha = citizen("Ann", 5, 40, 2);
        assertSame(alpha, TownMath.pickSenior(List.of(earlier, alpha)), "name A->Z is the last human tie-break");
        assertEquals(List.of(alpha, earlier, older), TownMath.seniorPool(List.of(older, earlier, alpha), 3));
        assertEquals(2, TownMath.seniorPool(List.of(older, earlier, alpha), 2).size());
        assertNull(TownMath.pickSenior(List.of()));
    }

    // ---- migration town choice ----

    @Test void migrationPicksFullerTownWithRoom() {
        var cap = new TownMath.TownSlot("cap", 3, 20, true, "Capital");
        var town2 = new TownMath.TownSlot("t2", 8, 20, false, "Bravo");
        var town3 = new TownMath.TownSlot("t3", 8, 20, false, "Alpha");
        assertEquals("t2", TownMath.pickMigrationTown(List.of(cap, town2)), "gravity: join the living town");
        assertEquals("t3", TownMath.pickMigrationTown(List.of(cap, town2, town3)), "name A->Z breaks the fullness tie");
        var full2 = new TownMath.TownSlot("t2", 20, 20, false, "Bravo");
        assertEquals("cap", TownMath.pickMigrationTown(List.of(cap, full2)), "a full town is skipped");
        var fullCap = new TownMath.TownSlot("cap", 20, 20, true, "Capital");
        assertEquals("", TownMath.pickMigrationTown(List.of(fullCap, full2)), "all full -> empty (caller falls back to the capital)");
    }

    @Test void migrationCapitalWinsTies() {
        var cap = new TownMath.TownSlot("cap", 5, 20, true, "Zulu");
        var other = new TownMath.TownSlot("t2", 5, 20, false, "Alpha");
        assertEquals("cap", TownMath.pickMigrationTown(List.of(other, cap)), "the capital wins an exact tie before names are read");
    }
}
