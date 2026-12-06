package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §67 addendum 7 (1.5.32, audit-fix NEW-A) — the NPC Detail Fire
 * arm: dismissal removes the record outright, so it runs the
 * ArmGate two-click discipline keyed per record (ArmGate.key).
 * First click on a record arms only; the second click on the SAME
 * record executes; clicking Fire on a DIFFERENT record re-arms —
 * it can never confirm the first record's dismissal; any other
 * action clears the gate, so the next Fire click is a first click
 * again. The text leg mirrors the same discipline with its
 * pending-map idiom, keyed by the same record id.
 */
class FireArmTest {

    @Test
    void fireKeyIsVerbPlusRecordId() {
        assertEquals("fire:rec-1", ArmGate.key("fire", "rec-1"));
        assertNotEquals(ArmGate.key("fire", "rec-1"), ArmGate.key("fire", "rec-2"));
    }

    @Test
    void firstFireClickArmsSecondExecutesAndDisarms() {
        ArmGate gate = new ArmGate();
        String key = ArmGate.key("fire", "rec-1");
        assertFalse(gate.click(key));          // arm only — nothing is dismissed
        assertTrue(gate.isArmed(key));
        assertTrue(gate.click(key));           // confirming click executes
        assertFalse(gate.isArmed(key));        // and the gate is spent
        assertFalse(gate.click(key));          // a third click is a fresh first click
    }

    @Test
    void firingAnotherRecordNeverConfirmsTheFirst() {
        ArmGate gate = new ArmGate();
        assertFalse(gate.click(ArmGate.key("fire", "rec-1")));  // arm rec-1
        assertFalse(gate.click(ArmGate.key("fire", "rec-2")));  // different record: re-arms, rec-1 NOT dismissed
        assertTrue(gate.isArmed(ArmGate.key("fire", "rec-2")));
        assertFalse(gate.isArmed(ArmGate.key("fire", "rec-1")));
        assertTrue(gate.click(ArmGate.key("fire", "rec-2")));   // only rec-2 can now execute
    }

    @Test
    void anotherActionClearsTheArm() {
        ArmGate gate = new ArmGate();
        gate.click(ArmGate.key("fire", "rec-1"));
        gate.clear();                                            // any other detail action disarms
        assertFalse(gate.click(ArmGate.key("fire", "rec-1")));   // back to a first click: arms, not executes
    }
}
