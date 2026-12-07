package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.List; import java.util.UUID;
import com.argutus.npcs.logic.BodyReconcileMath.Body;
import com.argutus.npcs.logic.BodyReconcileMath.BodyKind;
import com.argutus.npcs.logic.BodyReconcileMath.Plan;
import com.argutus.npcs.logic.BodyReconcileMath.RemovalReason;
class BodyReconcileMathTest {
    static final UUID V1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    static final UUID V2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
    static final UUID Z1 = UUID.fromString("00000000-0000-0000-0000-000000000011");
    static final UUID Z2 = UUID.fromString("00000000-0000-0000-0000-000000000012");
    static Body villager(UUID id, boolean linked){ return new Body(id, BodyKind.VILLAGER, linked); }
    static Body zombie(UUID id, boolean linked){ return new Body(id, BodyKind.ZOMBIE_VILLAGER, linked); }

    // §51.10 required case 1: villager + zombie duplicates — the villager is
    // the one body; the zombie is removed as an orphan (the manager's removal
    // is Entity.remove(): no death event, no memorial, no waterfall — the
    // record itself is never touched by the plan).
    @Test void villagerPlusZombieKeepsVillagerRemovesOrphan(){
        Plan p = BodyReconcileMath.plan(List.of(villager(V1, true), zombie(Z1, false)));
        assertEquals(V1, p.survivor());
        assertFalse(p.zombieStands());
        assertEquals(1, p.removals().size());
        assertEquals(Z1, p.removals().get(0).entityId());
        assertEquals(RemovalReason.ORPHAN_ZOMBIE, p.removals().get(0).reason());
    }
    @Test void twoVillagersExtraIsDuplicate(){
        Plan p = BodyReconcileMath.plan(List.of(villager(V1, true), villager(V2, false)));
        assertEquals(V1, p.survivor());
        assertEquals(1, p.removals().size());
        assertEquals(RemovalReason.DUPLICATE, p.removals().get(0).reason());
    }
    @Test void preferenceOrderDecidesSurvivor(){
        // The manager passes UUID-linked bodies first: the linked villager
        // survives over an unlinked one listed earlier in raw scan order.
        Plan p = BodyReconcileMath.plan(List.of(villager(V1, true), villager(V2, true), zombie(Z1, true)));
        assertEquals(V1, p.survivor());
        assertEquals(2, p.removals().size());
    }

    // §83 (1.5.46) required case: zombie-only record — NO auto-cure. The
    // zombie STANDS as the record's body (survivor = the zombie,
    // zombieStands true, nothing removed): no villager respawn, no cure.
    // Tyler's ruling 2026-12-06 supersedes the §51.10 auto-cure.
    @Test void zombieOnlyStandsAsZombieExistence(){
        Plan p = BodyReconcileMath.plan(List.of(zombie(Z1, false)));
        assertEquals(Z1, p.survivor());
        assertTrue(p.zombieStands());
        assertTrue(p.removals().isEmpty());
    }
    @Test void twoZombiesFirstStandsSecondIsDuplicate(){
        Plan p = BodyReconcileMath.plan(List.of(zombie(Z1, true), zombie(Z2, false)));
        assertEquals(Z1, p.survivor());
        assertTrue(p.zombieStands());
        assertEquals(1, p.removals().size());
        assertEquals(Z2, p.removals().get(0).entityId());
        assertEquals(RemovalReason.DUPLICATE, p.removals().get(0).reason());
    }

    // §51.10 required case 5: idempotence — the plan over its own result
    // (the survivor alone) is empty, for a living body and for a §83
    // standing zombie alike.
    @Test void sweepIsIdempotent(){
        Plan again = BodyReconcileMath.plan(List.of(villager(V1, true)));
        assertEquals(V1, again.survivor());
        assertTrue(again.removals().isEmpty());
        assertFalse(again.zombieStands());
        Plan empty = BodyReconcileMath.plan(List.of());
        assertNull(empty.survivor());
        assertTrue(empty.removals().isEmpty());
        assertFalse(empty.zombieStands());
        Plan zombieAgain = BodyReconcileMath.plan(List.of(zombie(Z1, true)));
        assertEquals(Z1, zombieAgain.survivor());
        assertTrue(zombieAgain.zombieStands());
        assertTrue(zombieAgain.removals().isEmpty());
    }

    // §51.10 required case 4: the spawn path refuses a second body when an
    // unlinked same-name body exists — any matching body blocks, of either
    // kind, linked or not; no body, no block.
    @Test void spawnBlockedByAnyMatchingBody(){
        assertTrue(BodyReconcileMath.spawnBlocked(List.of(zombie(Z1, false))));
        assertTrue(BodyReconcileMath.spawnBlocked(List.of(villager(V1, false))));
        assertFalse(BodyReconcileMath.spawnBlocked(List.of()));
    }

    // §51.10 required case 3: a name-matched orphan is LINKED for §77 — the
    // widened identity verdict feeds ZombieGuardMath, so a zombie whose
    // only identity is its name is sun-shielded and untransformable kin are
    // protected exactly like PDC-linked bodies.
    @Test void nameMatchedOrphanIsLinkedForZombieGuard(){
        assertTrue(BodyReconcileMath.identityLinked(false, false, true));
        assertTrue(BodyReconcileMath.identityLinked(true, false, false));
        assertTrue(BodyReconcileMath.identityLinked(false, true, false));
        assertFalse(BodyReconcileMath.identityLinked(false, false, false));
        assertTrue(ZombieGuardMath.blocksSunCombustion(
                BodyReconcileMath.identityLinked(false, false, true), true, true));
        assertTrue(ZombieGuardMath.blocksTransform(
                BodyReconcileMath.identityLinked(false, false, true), "ZOMBIE_VILLAGER"));
    }

    // The name road itself: the plugin's display format only — head before
    // the " — " separator, name or name + title; a bare name-tag never matches.
    @Test void nameRoadMatchesPluginDisplayFormat(){
        assertTrue(BodyReconcileMath.nameMatches("Dagna — Guard · Argutus", "Dagna"));
        assertTrue(BodyReconcileMath.nameMatches("Dagna the Elder — Guard · Argutus", "Dagna"));
        assertTrue(BodyReconcileMath.nameMatches("Mary Jane — Fisher · Argutus", "Mary Jane"));
    }
    @Test void nameRoadRejectsBareNamesAndStrangers(){
        assertFalse(BodyReconcileMath.nameMatches("Dagna", "Dagna"));
        assertFalse(BodyReconcileMath.nameMatches("Dagna", "Sigrun"));
        assertFalse(BodyReconcileMath.nameMatches("Sigrun — Guard · Argutus", "Dagna"));
        assertFalse(BodyReconcileMath.nameMatches("Dagnan — Guard · Argutus", "Dagna"));
        assertFalse(BodyReconcileMath.nameMatches(null, "Dagna"));
        assertFalse(BodyReconcileMath.nameMatches("Dagna — Guard · Argutus", null));
    }

    // The cure verdict (§51.10): living body + turned body = orphan removal
    // only; either one alone is the ordinary §77 road.
    @Test void cureOrphanOnlyWhenBothBodiesExist(){
        assertTrue(BodyReconcileMath.cureIsOrphanRemoval(true, true));
        assertFalse(BodyReconcileMath.cureIsOrphanRemoval(true, false));
        assertFalse(BodyReconcileMath.cureIsOrphanRemoval(false, true));
        assertFalse(BodyReconcileMath.cureIsOrphanRemoval(false, false));
    }
}
