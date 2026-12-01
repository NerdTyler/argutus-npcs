package com.argutus.npcs.logic;

import com.argutus.npcs.logic.QuestNeedsMath.Family;
import com.argutus.npcs.logic.QuestNeedsMath.Needs;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** §M/IA-2 (1.5.36, N-1) pins: needs→family selection matrix, runway suspension, description + spec shapes. */
class QuestNeedsMathTest {

    private static Needs needs(int injured, boolean guard, int foodDays, boolean stock, UUID pilgrim, boolean war, boolean bossExists) {
        return new Needs(injured, guard, foodDays, 5, stock, pilgrim, war, bossExists ? "boss-1" : "", bossExists, null);
    }

    @Test void injuriesSelectC2() {
        assertEquals(Family.C2, QuestNeedsMath.select(needs(2, false, 9, false, null, false, false)).orElseThrow());
    }

    @Test void guardPressureSelectsC2() {
        assertEquals(Family.C2, QuestNeedsMath.select(needs(0, true, 9, false, null, false, false)).orElseThrow());
    }

    @Test void lowFoodSelectsC1() {
        assertEquals(Family.C1, QuestNeedsMath.select(needs(0, false, 2, false, null, false, false)).orElseThrow());
    }

    @Test void stockNeedSelectsC1() {
        assertEquals(Family.C1, QuestNeedsMath.select(needs(0, false, 9, true, null, false, false)).orElseThrow());
    }

    @Test void pilgrimageSelectsC4() {
        assertEquals(Family.C4, QuestNeedsMath.select(needs(0, false, 9, false, UUID.randomUUID(), false, false)).orElseThrow());
    }

    @Test void pilgrimageOutranksThreat() {
        assertEquals(Family.C4, QuestNeedsMath.select(needs(3, true, 0, true, UUID.randomUUID(), true, true)).orElseThrow());
    }

    @Test void noNeedsSelectsNothing() {
        assertTrue(QuestNeedsMath.select(needs(0, false, 9, false, null, false, false)).isEmpty());
        assertTrue(QuestNeedsMath.select(null).isEmpty());
    }

    @Test void warSelectsF1() {
        assertEquals(Family.F1, QuestNeedsMath.select(needs(0, false, 9, false, null, true, false)).orElseThrow());
    }

    @Test void bossBountyOnlyWhenSourceExists() {
        assertTrue(QuestNeedsMath.select(needs(0, false, 9, false, null, false, false)).isEmpty());
        assertEquals(Family.C5, QuestNeedsMath.select(needs(0, false, 9, false, null, false, true)).orElseThrow());
    }

    @Test void familyToggleSuppressesSelection() {
        Needs n = new Needs(2, false, 9, 5, false, null, false, "", false, Set.of("C1"));
        assertTrue(QuestNeedsMath.select(n).isEmpty());
    }

    @Test void runwaySuspensionPredicate() {
        assertTrue(QuestNeedsMath.suspended(10, 30));
        assertFalse(QuestNeedsMath.suspended(30, 30));
        assertFalse(QuestNeedsMath.suspended(45, 30));
        assertFalse(QuestNeedsMath.suspended(0, 0)); // threshold 0 disables the gate
    }

    @Test void descriptionShapeIsExact() {
        assertEquals("Quest: C2 — Argutus", QuestNeedsMath.description(Family.C2, "Argutus"));
        assertEquals("Quest: C1 — ", QuestNeedsMath.description(Family.C1, null));
    }

    @Test void specShapes() {
        UUID pilgrim = UUID.randomUUID(), faction = UUID.randomUUID();
        Map<String, String> c4 = QuestNeedsMath.spec(Family.C4, "world;0;64;0", 32, 12, pilgrim, "PAPER", 16, "", faction);
        assertEquals(pilgrim.toString(), c4.get("citizenId"));
        assertEquals("32", c4.get("radius"));
        Map<String, String> c2 = QuestNeedsMath.spec(Family.C2, "world;1;64;2", 48, 12, null, "PAPER", 16, "", faction);
        assertEquals("world;1;64;2", c2.get("point"));
        assertEquals("12", c2.get("count"));
        Map<String, String> f1 = QuestNeedsMath.spec(Family.F1, "", 48, 3, null, "PAPER", 16, "", faction);
        assertEquals(faction.toString(), f1.get("posterFactionId"));
        Map<String, String> c1 = QuestNeedsMath.spec(Family.C1, "", 48, 12, null, "BREAD", 16, "", faction);
        assertEquals("BREAD", c1.get("item"));
        assertEquals("16", c1.get("amount"));
    }

    @Test void manualApplicability() {
        Needs calm = needs(0, false, 9, false, null, false, false);
        assertTrue(QuestNeedsMath.manualApplicable(Family.C1, calm));
        assertTrue(QuestNeedsMath.manualApplicable(Family.C3, calm));
        assertFalse(QuestNeedsMath.manualApplicable(Family.C2, calm));
        assertFalse(QuestNeedsMath.manualApplicable(Family.C4, calm));
        assertFalse(QuestNeedsMath.manualApplicable(Family.C5, calm));
        assertFalse(QuestNeedsMath.manualApplicable(Family.F1, calm));
        assertTrue(QuestNeedsMath.manualApplicable(Family.C4, needs(0, false, 9, false, UUID.randomUUID(), false, false)));
        assertTrue(QuestNeedsMath.manualApplicable(Family.C2, needs(1, false, 9, false, null, false, false)));
    }
}
