package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** §36.3 exploration parties: contiguity, Tyler's guard gate, travel, risk bands, losses, food. */
class ExplorationMathTest {

    @Test void contiguityDecidesWhetherAPartyIsNeeded() {
        assertFalse(ExplorationMath.requiresParty(32, 32), "exactly at the contiguous reach founds at once");
        assertFalse(ExplorationMath.requiresParty(10, 32));
        assertTrue(ExplorationMath.requiresParty(33, 32));
        assertTrue(ExplorationMath.requiresParty(Double.MAX_VALUE, 32), "no other claim at all = an expedition");
    }

    @Test void guardGateIsHard() {
        assertFalse(ExplorationMath.guardGate(0, 2));
        assertFalse(ExplorationMath.guardGate(1, 2), "one guard short refuses — Tyler's rule");
        assertTrue(ExplorationMath.guardGate(2, 2));
        assertTrue(ExplorationMath.guardGate(5, 2));
        assertTrue(ExplorationMath.guardGate(0, 0), "a zero minimum is a zero gate");
    }

    @Test void travelDaysScaleWithDistance() {
        assertEquals(1, ExplorationMath.travelDays(0, 100));
        assertEquals(1, ExplorationMath.travelDays(100, 100));
        assertEquals(2, ExplorationMath.travelDays(101, 100));
        assertEquals(10, ExplorationMath.travelDays(1000, 100));
        assertEquals(1, ExplorationMath.travelDays(5000, 0), "a broken speed config degrades to one day, never zero or negative");
    }

    @Test void riskBandsAndGuardEffect() {
        double base = ExplorationMath.riskChance(0, 0, 0.10, 0.05, 0.03, 0.02, 0.60);
        assertEquals(0.10, base, 1e-9);
        assertEquals(0.15, ExplorationMath.riskChance(1000, 0, 0.10, 0.05, 0.03, 0.02, 0.60), 1e-9, "distance adds risk");
        assertEquals(0.09, ExplorationMath.riskChance(1000, 2, 0.10, 0.05, 0.03, 0.02, 0.60), 1e-9, "every guard shaves the chance");
        assertEquals(0.02, ExplorationMath.riskChance(0, 50, 0.10, 0.05, 0.03, 0.02, 0.60), 1e-9, "the floor holds");
        assertEquals(0.60, ExplorationMath.riskChance(100000, 0, 0.10, 0.05, 0.03, 0.02, 0.60), 1e-9, "the cap holds");
    }

    @Test void outcomeBandsArePinned() {
        double risk = 0.20; // turned back below 0.08, bloodied below 0.20, intact at/above
        assertEquals(ExplorationMath.Outcome.TURNED_BACK, ExplorationMath.outcome(0.0, risk));
        assertEquals(ExplorationMath.Outcome.TURNED_BACK, ExplorationMath.outcome(0.079, risk));
        assertEquals(ExplorationMath.Outcome.BLOODIED, ExplorationMath.outcome(0.081, risk), "the worst 40% of the band turns back; the rest bleeds");
        assertEquals(ExplorationMath.Outcome.BLOODIED, ExplorationMath.outcome(0.199, risk));
        assertEquals(ExplorationMath.Outcome.INTACT, ExplorationMath.outcome(0.20, risk));
        assertEquals(ExplorationMath.Outcome.INTACT, ExplorationMath.outcome(0.99, risk));
        assertEquals(ExplorationMath.Outcome.INTACT, ExplorationMath.outcome(0.0, 0.0), "zero risk is a safe road");
    }

    @Test void lossesHitSettlersNotGuards() {
        assertEquals(0, ExplorationMath.losses(6, ExplorationMath.Outcome.INTACT));
        assertEquals(2, ExplorationMath.losses(6, ExplorationMath.Outcome.BLOODIED), "a third of the settlers");
        assertEquals(1, ExplorationMath.losses(2, ExplorationMath.Outcome.BLOODIED), "bloodied always costs at least one when there is anyone to lose");
        assertEquals(0, ExplorationMath.losses(0, ExplorationMath.Outcome.BLOODIED));
        assertEquals(3, ExplorationMath.losses(6, ExplorationMath.Outcome.TURNED_BACK), "turned back loses half");
        assertEquals(2, ExplorationMath.losses(5, ExplorationMath.Outcome.TURNED_BACK));
    }

    @Test void foodScalesWithTheWholeParty() {
        assertEquals(24, ExplorationMath.foodNeeded(8, 3), "leader + 5 settlers + 2 guards at 3 each");
        assertEquals(0, ExplorationMath.foodNeeded(0, 3));
    }
}
