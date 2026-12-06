package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 crime tests: theft pressure, skim size, catches, smuggling, black markets, fines. */
class CrimeMathTest {

    @Test void theftPressure() {
        // calm, honest citizen: only the 1% base temptation
        assertEquals(0.01, CrimeMath.theftProbability(false, 0.0), 0.001);
        assertFalse(CrimeMath.theftChance(false, 0.0, 0.50));
        // sly under full hardship is a real risk
        assertEquals(0.33, CrimeMath.theftProbability(true, 1.0), 0.001);
        assertTrue(CrimeMath.theftChance(true, 1.0, 0.20));
        assertFalse(CrimeMath.theftChance(true, 1.0, 0.50));
        // hardship alone (no trait) still pushes
        assertTrue(CrimeMath.theftProbability(false, 1.0) > CrimeMath.theftProbability(false, 0.0));
        assertTrue(CrimeMath.theftProbability(true, 0.0) > CrimeMath.theftProbability(false, 0.0));
    }

    @Test void theftSkimIsSmall() {
        assertEquals(0.02, CrimeMath.theftAmountFraction(0.0), 0.001);
        assertEquals(0.05, CrimeMath.theftAmountFraction(1.0), 0.001);
        assertEquals(20, CrimeMath.theftAmount(1000, 0.0));
        assertEquals(50, CrimeMath.theftAmount(1000, 1.0));
        assertEquals(0, CrimeMath.theftAmount(0, 0.5));
    }

    @Test void catchChanceFromCoverage() {
        assertEquals(0.0, CrimeMath.catchChance(0, 100), 0.001);   // no guards, no catch
        assertEquals(0.25, CrimeMath.catchChance(5, 50), 0.001);
        assertEquals(0.90, CrimeMath.catchChance(50, 50), 0.001);  // saturated cap
        assertEquals(0.0, CrimeMath.catchChance(5, 0), 0.001);
    }

    @Test void smugglingFollowsTheToll() {
        assertEquals(0.0, CrimeMath.smugglingChance(4, 10), 0.001);   // under half the cap: nobody bothers
        assertEquals(0.0, CrimeMath.smugglingChance(5, 10), 0.001);   // at half: still nothing
        assertEquals(0.4, CrimeMath.smugglingChance(10, 10), 0.001);  // at the cap: real trade
        assertEquals(0.85, CrimeMath.smugglingChance(30, 10), 0.001); // gouging tolls saturate
        assertTrue(CrimeMath.smugglingChance(9, 10) > CrimeMath.smugglingChance(6, 10));
        assertEquals(0.05, CrimeMath.smugglerCatchChance(0.0), 0.001);
        assertEquals(0.75, CrimeMath.smugglerCatchChance(1.0), 0.001);
    }

    @Test void blackMarketsAndFines() {
        assertTrue(CrimeMath.blackMarketAppears(true, false));
        assertTrue(CrimeMath.blackMarketAppears(false, true));
        assertTrue(CrimeMath.blackMarketAppears(true, true));
        assertFalse(CrimeMath.blackMarketAppears(false, false));
        assertEquals(200.0, CrimeMath.fineFor(100, 2.0), 0.001);
        assertEquals(0.0, CrimeMath.fineFor(100, 0.0), 0.001);
    }
}
