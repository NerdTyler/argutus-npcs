package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 POW tests: capture gating, ransoms, escapes, execution infamy. */
class CaptureMathTest {

    @Test void captureNeedsDefeatAndPolicy() {
        assertTrue(CaptureMath.captureRoll(true, true, 0.65, 0.50));
        assertFalse(CaptureMath.captureRoll(true, true, 0.65, 0.80));
        assertFalse(CaptureMath.captureRoll(false, true, 1.0, 0.0)); // not defeated: no capture
        assertFalse(CaptureMath.captureRoll(true, false, 1.0, 0.0)); // kill-policy attacker takes no prisoners
        assertTrue(CaptureMath.baseCaptureChance(true) > CaptureMath.baseCaptureChance(false)); // guards > civilians
        assertEquals(0.65, CaptureMath.baseCaptureChance(true), 0.001);
        assertEquals(0.40, CaptureMath.baseCaptureChance(false), 0.001);
    }

    @Test void ransoms() {
        assertEquals(100.0, CaptureMath.ransomFor("CIVILIAN", 0, 100, 25), 0.001);
        assertEquals(175.0, CaptureMath.ransomFor("CIVILIAN", 3, 100, 25), 0.001);
        assertEquals(262.5, CaptureMath.ransomFor("GUARD", 3, 100, 25), 0.001);   // guards 1.5x
        assertEquals(525.0, CaptureMath.ransomFor("LEADER", 3, 100, 25), 0.001);  // leaders 3x
        assertEquals(100.0, CaptureMath.ransomFor(null, 0, 100, 25), 0.001);
    }

    @Test void escapeChances() {
        assertEquals(0.30, CaptureMath.escapeChance(0.30, 0.0, false), 0.001); // unguarded: full base
        assertEquals(0.06, CaptureMath.escapeChance(0.30, 1.0, false), 0.001); // full coverage cuts 80%
        assertEquals(0.15, CaptureMath.escapeChance(0.30, 0.0, true), 0.001);  // thralls at half rate
        assertEquals(0.03, CaptureMath.escapeChance(0.30, 1.0, true), 0.001);
        assertTrue(CaptureMath.escapeChance(5.0, 0.0, false) <= 0.95);          // clamped
    }

    @Test void executionInfamy() {
        assertEquals(2, CaptureMath.EXECUTION_INFAMY);
        assertEquals(1.0, CaptureMath.executionAtrocityMultiplier(), 0.001); // base 1.0; caller adds the infamy
    }
}
