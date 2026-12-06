package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §67 addendum 5 (1.5.30, GUI-flow L-3) — the Great Projects arm:
 * Abandon/Demolish run the plugin's two-click discipline. First
 * click arms only; the second click on the SAME project+verb
 * executes; arming another target replaces the arm (nothing
 * half-executes); a selection change clears it.
 */
class ArmGateTest {

    @Test
    void firstClickArmsSecondClickExecutes() {
        ArmGate gate = new ArmGate();
        assertFalse(gate.click("proj-1:abandon"));      // arm only — nothing executes
        assertTrue(gate.isArmed("proj-1:abandon"));
        assertTrue(gate.click("proj-1:abandon"));       // confirming click executes
        assertFalse(gate.isArmed("proj-1:abandon"));    // and disarms
        assertNull(gate.armed());
    }

    @Test
    void armingAnotherTargetReplacesTheArm() {
        ArmGate gate = new ArmGate();
        assertFalse(gate.click("proj-1:demolish"));
        assertFalse(gate.click("proj-2:demolish"));     // different project: re-arms, never executes proj-1
        assertEquals("proj-2:demolish", gate.armed());
        assertFalse(gate.isArmed("proj-1:demolish"));
    }

    @Test
    void verbsArmIndependentlyOnTheSameProject() {
        ArmGate gate = new ArmGate();
        assertFalse(gate.click("proj-1:abandon"));
        assertFalse(gate.click("proj-1:demolish"));     // switching verb re-arms, does not confirm Abandon
        assertEquals("proj-1:demolish", gate.armed());
    }

    @Test
    void selectionChangeClearsTheArm() {
        ArmGate gate = new ArmGate();
        gate.click("proj-1:abandon");
        gate.clear();                                    // player selected another project
        assertFalse(gate.isArmed("proj-1:abandon"));
        assertFalse(gate.click("proj-1:abandon"));       // back to a first click: arms, not executes
    }
}
