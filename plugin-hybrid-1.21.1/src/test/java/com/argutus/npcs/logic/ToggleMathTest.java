package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
/** Per-faction NPC toggle invariants (Tyler 2026-11-27). */
class ToggleMathTest {
    @Test void cooldownEnforced() {
        assertTrue(ToggleMath.canToggle(-1, 10, 3));
        assertFalse(ToggleMath.canToggle(9, 10, 3));
        assertTrue(ToggleMath.canToggle(7, 10, 3));
    }
    @Test void windDownSpreadsAndFinishes() {
        assertEquals(4, ToggleMath.windDownBatch(10, 3));
        assertEquals(10, ToggleMath.windDownBatch(10, 0));
        assertEquals(0, ToggleMath.windDownBatch(0, 3));
        assertEquals(1, ToggleMath.windDownBatch(1, 3));
    }
    @Test void payoutInvariantNoCitizenLeavesUnpaidWhatTreasuryCovers() {
        var full = ToggleMath.windDownPayout(500, 120);
        assertEquals(120, full.paid(), 0.001); assertEquals(0, full.debt(), 0.001);
        var short_ = ToggleMath.windDownPayout(50, 120);
        assertEquals(50, short_.paid(), 0.001); assertEquals(70, short_.debt(), 0.001); // debt recorded, not forgiven
        var broke = ToggleMath.windDownPayout(0, 120);
        assertEquals(0, broke.paid(), 0.001); assertEquals(120, broke.debt(), 0.001);
        assertEquals(0, ToggleMath.windDownPayout(500, 0).debt(), 0.001);
    }
    @Test void destinationFilterAndTierFreeze() {
        assertFalse(ToggleMath.destinationEligible(false));
        assertTrue(ToggleMath.destinationEligible(true));
        assertFalse(ToggleMath.tierProgressionAllowed(false)); // frozen, grandfathered — never stripped
        assertTrue(ToggleMath.tierProgressionAllowed(true));
    }
}
