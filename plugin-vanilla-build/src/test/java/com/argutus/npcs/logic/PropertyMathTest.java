package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §52 property & investment: appraisal over a priced bill, the
 * willing-seller boundary, escrow-first draws, share math under
 * the 49% cap, rent payouts at the ROI line, and pro-rata refunds.
 */
class PropertyMathTest {
    private static final double EPS = 1e-9;

    @Test
    void unitsFollowBedCapacity() {
        assertEquals(2, PropertyMath.unitsForTemplate("CITIZEN_HOUSE"));
        assertEquals(2, PropertyMath.unitsForTemplate("HUT"));
        assertEquals(0, PropertyMath.unitsForTemplate("BAKERY"));
        assertEquals(0, PropertyMath.unitsForTemplate("TEMPLE"));
    }

    @Test
    void appraisalPricesTheBillAndDividesByUnits() {
        Map<String, Integer> bill = Map.of("OAK_LOG", 100, "STONE_BRICKS", 50);
        Map<String, Double> prices = Map.of("OAK_LOG", 0.74, "STONE_BRICKS", 0.53);
        // (100×0.74 + 50×0.53) / 2 units = (74 + 26.5) / 2 = 50.25
        assertEquals(50.25, PropertyMath.appraisal(bill, prices, 2), EPS);
        assertEquals(0, PropertyMath.appraisal(bill, prices, 0), EPS);
        // An unpriced item contributes nothing (the caller supplies the flat fallback in the price map).
        assertEquals(37.0, PropertyMath.appraisal(bill, Map.of("OAK_LOG", 0.74), 2), EPS);
    }

    @Test
    void willingSellerBoundaryIsStrict() {
        assertTrue(PropertyMath.willingSeller(19.99, 20, false, 0.99, 0.05));  // below threshold: sells
        assertFalse(PropertyMath.willingSeller(20, 20, false, 0.0, 0.05));      // AT threshold: not poor
        assertFalse(PropertyMath.willingSeller(50, 20, false, 0.0, 0.05));      // no spare beds: no chance sale
        assertTrue(PropertyMath.willingSeller(50, 20, true, 0.04, 0.05));       // spare beds + roll under chance
        assertFalse(PropertyMath.willingSeller(50, 20, true, 0.05, 0.05));      // roll at chance: no
    }

    @Test
    void seededRollIsDeterministicAndBounded() {
        double a = PropertyMath.seededRoll("citizen-7|day-12");
        assertEquals(a, PropertyMath.seededRoll("citizen-7|day-12"), EPS);
        assertTrue(a >= 0 && a < 1);
    }

    @Test
    void escrowDrawsFirstAndNeverOverdraws() {
        assertEquals(80, PropertyMath.escrowDraw(80, 200), EPS);
        assertEquals(200, PropertyMath.escrowDraw(500, 200), EPS);
        assertEquals(0, PropertyMath.escrowDraw(0, 200), EPS);
        assertEquals(0, PropertyMath.escrowDraw(80, 0), EPS);
    }

    @Test
    void shareMathCapsAtTheMaxShare() {
        // 30% funded → positions share 30% of income; 100% funded → capped at 49%.
        assertEquals(0.30, PropertyMath.incomeShareTotal(300, 1000, 0.49), EPS);
        assertEquals(0.49, PropertyMath.incomeShareTotal(1000, 1000, 0.49), EPS);
        assertEquals(0.49, PropertyMath.incomeShareTotal(2000, 1000, 0.49), EPS);
        // A 1/4 contributor of a 30%-funded project holds 7.5% of income.
        assertEquals(0.075, PropertyMath.positionShare(75, 300, 0.30), EPS);
        assertEquals(0, PropertyMath.positionShare(75, 0, 0.30), EPS);
    }

    @Test
    void rentPayoutsRespectSharesAndTheRoiLine() {
        // Pool 100, shares 0.3 / 0.19: raw 30 / 19. Second position has only 10 of ROI room left.
        double[] out = PropertyMath.rentPayouts(100,
                new double[]{0.3, 0.19}, new double[]{100, 100}, new double[]{0, 140}, 1.5);
        assertEquals(30, out[0], EPS);
        assertEquals(10, out[1], EPS); // capped at 150 − 140
        // The capped 9 stays with the treasury — payouts never exceed the pool's split.
        assertTrue(out[0] + out[1] <= 100);
    }

    @Test
    void retirementBoundaryAtTheCapLine() {
        assertFalse(PropertyMath.retired(100, 149.99, 1.5));
        assertTrue(PropertyMath.retired(100, 150, 1.5));
        assertTrue(PropertyMath.retired(100, 200, 1.5));
        assertFalse(PropertyMath.retired(0, 0, 1.5)); // no principal: never a position
    }

    @Test
    void rentDueIsCappedAtThePurse() {
        assertEquals(2, PropertyMath.rentDue(50, 2), EPS);
        assertEquals(1.25, PropertyMath.rentDue(1.25, 2), EPS); // partial payment, no debt
        assertEquals(0, PropertyMath.rentDue(0, 2), EPS);
    }

    @Test
    void prorataSplitsByWeight() {
        assertArrayEquals(new double[]{25, 75}, PropertyMath.prorata(100, new double[]{1, 3}), EPS);
        assertArrayEquals(new double[]{0, 0}, PropertyMath.prorata(100, new double[]{0, 0}), EPS);
        assertArrayEquals(new double[]{0, 0}, PropertyMath.prorata(0, new double[]{1, 3}), EPS);
    }
}
