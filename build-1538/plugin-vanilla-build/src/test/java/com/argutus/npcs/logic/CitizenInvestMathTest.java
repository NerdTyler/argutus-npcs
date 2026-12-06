package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Citizen investing arithmetic (Companies SPEC 19.15): the threshold
 * is sacred (only the EXCESS is ever invested), the fraction clamps,
 * share sizing includes the spread, and target choice is
 * deterministic - fewest held first, so a citizen's book diversifies
 * by accumulation rather than by dice.
 */
class CitizenInvestMathTest {

    @Test
    void onlyTheExcessAboveTheThresholdIsEverInvested() {
        assertEquals(0, CitizenInvestMath.excess(500, 500), 0.001);
        assertEquals(0, CitizenInvestMath.excess(499.99, 500), 0.001);
        assertEquals(300, CitizenInvestMath.excess(800, 500), 0.001);
        // Budget = fraction of the excess, never of the whole purse:
        // a 10,000 purse at threshold 500 and fraction 0.25 budgets 2,375,
        // NOT 2,500 - the keep-back is untouchable by construction.
        assertEquals(2375, CitizenInvestMath.investBudget(10_000, 500, 0.25), 0.001);
        assertEquals(0, CitizenInvestMath.investBudget(500, 500, 0.25), 0.001);
        // Fraction clamps to [0,1] whatever a config says.
        assertEquals(500, CitizenInvestMath.investBudget(1000, 500, 7.5), 0.001);
        assertEquals(0, CitizenInvestMath.investBudget(1000, 500, -2), 0.001);
    }

    @Test
    void shareSizingIncludesTheSpread() {
        // At price 10 with a 5% spread a share really costs 10.50:
        // a 105 budget buys exactly 10, never 11 - sizing mirrors the
        // quote Companies will actually charge the purse.
        assertEquals(10, CitizenInvestMath.sharesFor(105, 10, 5));
        assertEquals(9, CitizenInvestMath.sharesFor(104.99, 10, 5));
        assertEquals(0, CitizenInvestMath.sharesFor(10.49, 10, 5));
        assertEquals(0, CitizenInvestMath.sharesFor(0, 10, 5));
        assertEquals(0, CitizenInvestMath.sharesFor(100, 0, 5));
    }

    @Test
    void targetOrderIsFewestHeldFirstAndDeterministic() {
        UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        UUID c = UUID.fromString("00000000-0000-0000-0000-00000000000c");
        List<UUID> listed = List.of(c, a, b);
        Map<UUID, Integer> held = Map.of(a, 5, b, 0, c, 5);
        // b (0 held) first; a before c on the id tie-break at 5 each.
        assertEquals(List.of(b, a, c), CitizenInvestMath.targetOrder(listed, held));
        // Same inputs, same order, every time (no dice in the market).
        assertEquals(CitizenInvestMath.targetOrder(listed, held),
                CitizenInvestMath.targetOrder(listed, held));
        assertTrue(CitizenInvestMath.targetOrder(List.of(), Map.of()).isEmpty());
    }
}
