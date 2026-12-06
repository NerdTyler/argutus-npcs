package com.argutus.npcs.logic;
import com.argutus.npcs.model.NpcRole;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*; import java.util.Set; import java.util.TreeSet;

/**
 * §67 (1.5.25) interface-parity pins: the GUI ladders are pure cycles,
 * and the citizen-hire row's data source is the role enum itself —
 * V-01 was the GUI's hardcoded list silently missing HEALER/PRIEST.
 */
class Section67ParityTest {
    @Test void hireDaysCycleIsThePostedLadder(){
        assertEquals(14, GuiSteps.nextHireDays(7));
        assertEquals(30, GuiSteps.nextHireDays(14));
        assertEquals(60, GuiSteps.nextHireDays(30));
        assertEquals(7, GuiSteps.nextHireDays(60), "the ladder wraps to the default term");
        assertEquals(7, GuiSteps.nextHireDays(99), "unknown values fall back to the default term");
    }
    @Test void roeCycleMatchesTheTextTokens(){
        assertEquals("CAPTURE_PREFERRED", GuiSteps.nextRoe("SOLDIERS_ONLY"));
        assertEquals("WEAPONS_FREE", GuiSteps.nextRoe("CAPTURE_PREFERRED"));
        assertEquals("SOLDIERS_ONLY", GuiSteps.nextRoe("WEAPONS_FREE"));
        assertEquals("SOLDIERS_ONLY", GuiSteps.nextRoe(null), "null reads as the default ROE");
    }
    @Test void counterStepsAreAbsoluteAndWrap(){
        assertEquals(10, GuiSteps.nextCounterStep(0));
        assertEquals(25, GuiSteps.nextCounterStep(10));
        assertEquals(50, GuiSteps.nextCounterStep(30), "a free-typed value steps UP to the next rung");
        assertEquals(250, GuiSteps.nextCounterStep(100));
        assertEquals(0, GuiSteps.nextCounterStep(250), "the top rung wraps to silence");
    }
    @Test void supportAmountsCycle(){
        assertEquals(250, GuiSteps.nextSupportAmount(100));
        assertEquals(1000, GuiSteps.nextSupportAmount(500));
        assertEquals(100, GuiSteps.nextSupportAmount(2500), "the top amount wraps to the floor");
    }
    @Test void citizenHireSetIsExactlyTheNonWorkerRoles(){
        Set<String> citizens = new TreeSet<>();
        for (NpcRole r : NpcRole.values()) if (!r.isWorkerRole()) citizens.add(r.name());
        assertEquals(Set.of("RESIDENT", "BANKER", "BROKER", "SHOPKEEPER", "HEALER", "PRIEST"), citizens,
                "V-01: the GUI hire row iterates this set — HEALER and PRIEST must never fall out of it again");
    }
}
