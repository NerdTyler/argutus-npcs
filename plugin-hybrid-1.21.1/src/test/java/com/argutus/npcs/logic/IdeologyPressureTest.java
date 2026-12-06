package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IdeologyPressureTest {

    @Test void vectorTable() {
        assertTrue(IdeologyPressure.pushStrength("fascist") > IdeologyPressure.pushStrength("feudal"));
        assertTrue(IdeologyPressure.pushStrength("theocracy") >= 0.9);
        assertTrue(IdeologyPressure.pushStrength("warband") < 0.1);
        assertTrue(IdeologyPressure.resistance("republic") < IdeologyPressure.resistance("junta")); // open society
        assertEquals(0.0, IdeologyPressure.resistance("anarchist"), 0.001);
        assertFalse(IdeologyPressure.campaignCanAim("anarchist")); // unsteerable
        assertTrue(IdeologyPressure.campaignCanAim("fascist"));
    }

    @Test void distanceMatrix() {
        assertEquals(0.0, IdeologyPressure.ideologicalDistance("fascist", "fascist"), 0.001);
        assertTrue(IdeologyPressure.ideologicalDistance("fascist", "monarchy")
                < IdeologyPressure.ideologicalDistance("fascist", "collective"));
        assertTrue(IdeologyPressure.ideologicalDistance("anarchist", "collective")
                < IdeologyPressure.ideologicalDistance("anarchist", "junta"));
        assertEquals(1.0, IdeologyPressure.ideologicalDistance("theocracy", "anarchist"), 0.001);
    }

    @Test void susceptibilityScalesWithMisery() {
        double content = IdeologyPressure.susceptibility(0, 0, 0, false);
        double miserable = IdeologyPressure.susceptibility(0.8, 0.5, 4, true);
        assertTrue(miserable > content * 5);
        assertTrue(IdeologyPressure.susceptibility(1, 1, 10, true) <= 3.0);
    }

    @Test void driftComposition() {
        // a thriving strong-push source into an open, unhappy target drifts fast
        double fast = IdeologyPressure.dailyDrift(1.0, "fascist", "republic", 2.0, 1.0, 0, 1.0);
        // the same source into a resistant, content, ideologically-distant target barely moves
        double slow = IdeologyPressure.dailyDrift(1.0, "fascist", "collective", 0.25, 1.0, 0, 1.0);
        assertTrue(fast > slow * 3);
        // campaigns need a channel: infrastructure bonus raises flow
        double road = IdeologyPressure.dailyDrift(1.0, "collective", "republic", 1.0, 1.0, 0.5, 1.0);
        double subway = IdeologyPressure.dailyDrift(1.0, "collective", "republic", 1.0, 1.0, 0.5, 1.5);
        assertTrue(subway > road);
        // oligarchy trade pull doubles
        assertEquals(IdeologyPressure.tradePull(5000, "republic") * 2,
                IdeologyPressure.tradePull(5000, "oligarchy"), 0.001);
        assertTrue(IdeologyPressure.migrantCarry(4) > 0);
    }

    @Test void stagesAndFlipRules() {
        assertEquals(IdeologyPressure.Stage.NONE, IdeologyPressure.stageFor(5));
        assertEquals(IdeologyPressure.Stage.AWARENESS, IdeologyPressure.stageFor(10));
        assertEquals(IdeologyPressure.Stage.MOVEMENT, IdeologyPressure.stageFor(25));
        assertEquals(IdeologyPressure.Stage.PRESSURE, IdeologyPressure.stageFor(40));
        assertEquals(IdeologyPressure.Stage.FLIP_READY, IdeologyPressure.stageFor(60));
        assertEquals("National Revival Front", IdeologyPressure.movementName("fascist"));
        assertEquals("Workers' Committees", IdeologyPressure.movementName("collective"));
        // flip needs share + trigger + NPC target
        assertTrue(IdeologyPressure.flipEligible(65, true, false));
        assertFalse(IdeologyPressure.flipEligible(65, false, false));
        assertFalse(IdeologyPressure.flipEligible(45, true, false));
        // PLAYER FACTIONS NEVER FLIP — hard supremacy rule
        assertFalse(IdeologyPressure.flipEligible(95, true, true));
        assertEquals(IdeologyPressure.Stage.PRESSURE, IdeologyPressure.effectiveStage(95, true));
        assertEquals(IdeologyPressure.Stage.FLIP_READY, IdeologyPressure.effectiveStage(95, false));
    }
}
