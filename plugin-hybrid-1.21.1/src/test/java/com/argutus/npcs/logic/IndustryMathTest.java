package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * §56 industry arithmetic: production (floored, multiplier-read),
 * the 25%-of-remaining-cap tranche pacing, the revenue net, and
 * the dividend pool/arrears protocol.
 */
class IndustryMathTest {
    private static final double EPS = 1e-9;

    @Test
    void productionIsWorkersTimesPerWorkerTimesMultiplierFloored() {
        assertEquals(24, IndustryMath.productionUnits(3, 8, 1.0));
        assertEquals(26, IndustryMath.productionUnits(3, 8, 1.1));   // contented bonus, floored
        assertEquals(0, IndustryMath.productionUnits(3, 8, 0.0));    // on strike: nothing
        assertEquals(0, IndustryMath.productionUnits(0, 8, 1.0));
        assertEquals(0, IndustryMath.productionUnits(3, 0, 1.0));
        assertEquals(7, IndustryMath.productionUnits(1, 8, 0.9));
    }

    @Test
    void trancheIsAtMostAQuarterOfTheRemainingCap() {
        assertEquals(25, IndustryMath.trancheSize(1000, 100));  // 25% of 100
        assertEquals(100, IndustryMath.trancheSize(100, 1000));  // stock binds
        assertEquals(2, IndustryMath.trancheSize(1000, 10));     // 25% pacing binds at the tail too (floor(2.5))
        assertEquals(1, IndustryMath.trancheSize(1000, 3));      // a small cap still moves: max(1, floor(0.75))
        assertEquals(1, IndustryMath.trancheSize(1000, 1));
        assertEquals(0, IndustryMath.trancheSize(1000, 0));
        assertEquals(0, IndustryMath.trancheSize(0, 100));
    }

    @Test
    void revenueNetIsIncomeMinusWagesActuallyPaid() {
        assertEquals(150.0, IndustryMath.revenueNet(100, 200, 150), EPS);
        assertEquals(-30.0, IndustryMath.revenueNet(0, 20, 50), EPS);
        assertEquals(0.0, IndustryMath.revenueNet(0, 0, 0), EPS);
    }

    @Test
    void dividendPoolCarriesArrearsAndIgnoresLosses() {
        assertEquals(120.0, IndustryMath.poolDue(20, 100), EPS);
        assertEquals(20.0, IndustryMath.poolDue(20, -50), EPS);   // a losing day adds nothing
        assertEquals(100.0, IndustryMath.poolDue(0, 100), EPS);
        assertEquals(0.0, IndustryMath.poolDue(0, -10), EPS);
        assertEquals(0.0, IndustryMath.poolDue(-5, -10), EPS);    // arrears never go negative
    }

    @Test
    void dividendArrearsAreOnlyWhatTheTreasuryCouldNotCover() {
        assertEquals(30.0, IndustryMath.dividendArrears(100, 70), EPS);
        assertEquals(0.0, IndustryMath.dividendArrears(100, 100), EPS);
        assertEquals(0.0, IndustryMath.dividendArrears(100, 140), EPS);
        assertEquals(0.0, IndustryMath.dividendArrears(0, 0), EPS);
    }
}
