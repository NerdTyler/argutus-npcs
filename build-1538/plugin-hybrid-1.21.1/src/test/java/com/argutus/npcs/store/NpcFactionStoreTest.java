package com.argutus.npcs.store;

import com.argutus.npcs.logic.ContributionMath;
import com.argutus.npcs.logic.FactionDirectorMath;
import com.argutus.npcs.logic.GrowthLoopMath;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 store codec tests: entries later waves depend on must round-trip losslessly. */
class NpcFactionStoreTest {

    @Test void factionEntryRoundTrip() {
        var e = new NpcFactionStore.FactionEntry();
        e.factionId = "11111111-1111-1111-1111-111111111111";
        e.name = "Monarchy Reach 123";
        e.governmentId = "monarchy";
        e.control = ContributionMath.Control.DIRECTOR;
        e.persona = ""; // politics wave fills this slot
        e.foundedDay = 42;
        e.origin = "SEEDED";
        e.founderNpcId = "22222222-2222-2222-2222-222222222222";
        e.capitalRef = "world;100;64;200";
        e.stage = GrowthLoopMath.Stage.SEEDLING;
        e.beds = 6;
        NpcFactionStore.logFaction(e, 42, "Seeded as a Seedling town.");
        var back = NpcFactionStore.FactionEntry.fromMap(e.toMap());
        assertEquals(e.factionId, back.factionId);
        assertEquals(e.name, back.name);
        assertEquals(ContributionMath.Control.DIRECTOR, back.control, "default control is DIRECTOR");
        assertEquals(GrowthLoopMath.Stage.SEEDLING, back.stage);
        assertEquals(42, back.foundedDay);
        assertEquals(6, back.beds);
        assertEquals(1, back.log.size());
    }

    @Test void directorEntryDefaultsAndRoundTrip() {
        var e = new NpcFactionStore.DirectorEntry();
        assertEquals(FactionDirectorMath.Mandate.OFF, e.mandate, "mandate defaults OFF (SS25.7)");
        assertEquals(GrowthLoopMath.Posture.MAINTAIN, e.posture, "posture defaults MAINTAIN (SS25.12 mirror)");
        e.factionId = "33333333-3333-3333-3333-333333333333";
        e.mandate = FactionDirectorMath.Mandate.VICEROY;
        e.posture = GrowthLoopMath.Posture.GROW;
        e.populationTarget = 18;
        e.claimQueue.add("world,100,200,7");
        NpcFactionStore.logActivity(e, 7, "POST_BUY_CONTRACT", 40, "Food reserve", "CONTRACT", "44444444-4444-4444-4444-444444444444");
        var back = NpcFactionStore.DirectorEntry.fromMap(e.toMap());
        assertEquals(FactionDirectorMath.Mandate.VICEROY, back.mandate);
        assertEquals(GrowthLoopMath.Posture.GROW, back.posture);
        assertEquals(18, back.populationTarget);
        assertEquals(1, back.claimQueue.size());
        assertEquals(1, back.activityLog.size());
        assertTrue(back.activityLog.get(0).contains("CONTRACT"), "undo reference survives the round-trip");
    }

    @Test void controlForDefaultsUnaffected() {
        // Storage honors the state machine the politics wave will drive.
        assertEquals(ContributionMath.Control.DIRECTOR,
                ContributionMath.controlFor(false, false, 0, 14));
        assertEquals(ContributionMath.Control.PLAYER_LEADER,
                ContributionMath.controlFor(true, false, 3, 14));
        assertEquals(ContributionMath.Control.REGENCY,
                ContributionMath.controlFor(true, false, 14, 14));
    }
}
