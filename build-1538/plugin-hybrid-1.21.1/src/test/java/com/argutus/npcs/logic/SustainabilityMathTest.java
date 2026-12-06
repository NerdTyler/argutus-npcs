package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §65 (1.5.23) sustainability: the reference city ledger breaks
 * even with its margin, the thin-market sensitivity compresses
 * but survives, the badly-run town still drains hard, no income
 * appears from nothing, the bad-month stress leaves the city
 * intact, and the runway math the Director's new gate reads.
 *
 * The reference town (SPEC §65.2): a FASCIST capital at CITY
 * scale — 20 citizens, 19 of them staffing industries (material:
 * 4 miners, 6 woodcutters, 3 diggers; food: 3 farmers, 1 baker,
 * 1 fisher, 1 hunter), 1 civic hand. Prices are the 2026-11-29
 * live Divinity reads (cobblestone 0.47, oak log 0.74) with
 * gravel at a conservative assumed 0.35. Market cases: healthy
 * (day-start quantity 6,000 → the §65 fascist cap passes 240
 * units/item) and thin (3,000 → 120 units/item).
 */
class SustainabilityMathTest {
    private static final double EPS = 1e-6;

    private static List<SustainabilityMath.GoodLine> goods(int dayStartQty) {
        var policy = MarketPolicyMath.defaultPolicy("fascist");
        int cap = MarketPolicyMath.capUnits(policy, dayStartQty, 1.0);
        double mult = SustainabilityMath.govOutputMult("fascist");
        return List.of(
                new SustainabilityMath.GoodLine(IndustryMath.productionUnits(4, 28, mult), 0.47, cap),
                new SustainabilityMath.GoodLine(IndustryMath.productionUnits(6, 28, mult), 0.74, cap),
                new SustainabilityMath.GoodLine(IndustryMath.productionUnits(3, 28, mult), 0.35, cap));
    }

    /** The well-run reference day: output 28 (§65), fascist floor 1.10 on staff wages, rent at the §53 cap of 4. */
    private static SustainabilityMath.Ledger wellRun(int dayStartQty) {
        return SustainabilityMath.cityLedger(20, 19, 25, 1.10, 0.80, 1, 140,
                goods(dayStartQty), 4, 20, 5, 0);
    }

    // ------------------------------------------------------------ the ledgers

    @Test void wellRunCityBreaksEvenWithMargin() {
        var l = wellRun(6000);
        assertEquals(547.5, l.wagesOut(), EPS);
        assertEquals(438.0, l.spendBackIn(), EPS);
        assertEquals(226.17, l.industrySalesIn(), 0.01);
        assertEquals(707.5, l.totalOut(), EPS);
        assertTrue(l.net() > 0, "the well-run city is in the black: net " + l.net());
        assertTrue(l.marginPct() >= 5 && l.marginPct() <= 15,
                "margin in the §65 band (+5–15%), was " + l.marginPct());
    }

    @Test void thinMarketCompressesTheMarginButTheCitySurvives() {
        var healthy = wellRun(6000);
        var thin = wellRun(3000);
        assertEquals(177.4, thin.industrySalesIn(), 0.01, "the §56.3 caps visibly bind in a thin market");
        assertTrue(thin.net() < healthy.net());
        assertTrue(thin.net() > -0.015 * thin.totalOut(),
                "thin-market net stays within 1.5% of spend of break-even, was " + thin.net());
    }

    @Test void badlyRunTownStillDrainsHard() {
        // Same 20 citizens, Director off: industries unstaffed, food bought on
        // contract, rents drifting at the §52 default, no visitors.
        var l = SustainabilityMath.cityLedger(20, 0, 25, 1.0, 0.80, 1, 140,
                List.of(), 2, 20, 0, 80);
        assertEquals(740, l.totalOut(), EPS);
        assertEquals(440, l.totalIn(), EPS);
        assertEquals(-300, l.net(), EPS);
        assertTrue(l.net() <= -250, "a badly run town drains hard — sustainability is earned");
    }

    @Test void noIncomeFromNothing() {
        // Every IN line traces to its rail: kill the rails and the income is gone.
        var l = SustainabilityMath.cityLedger(20, 19, 25, 1.10, 0.80, 1, 140,
                List.of(), 0, 20, 0, 0);
        assertEquals(0, l.industrySalesIn(), EPS);
        assertEquals(0, l.rentIn(), EPS);
        assertEquals(0, l.tourismIn(), EPS);
        assertEquals(l.spendBackIn(), l.totalIn(), EPS, "only the §16 spend-back remains");
        assertTrue(l.spendBackIn() <= l.wagesOut(), "spend-back never exceeds the wages it recirculates");
        // Sales never exceed production, and never exceed the guardrail cap.
        assertEquals(10, new SustainabilityMath.GoodLine(1000, 1.0, 10).income(), EPS);
        assertEquals(10, new SustainabilityMath.GoodLine(5, 2.0, 10).income(), EPS);
        assertEquals(0, new SustainabilityMath.GoodLine(100, 0.0, 50).income(), EPS);
    }

    // ------------------------------------------------------------ the stress month

    @Test void badMonthLeavesTheCityIntact() {
        var base = wellRun(6000);
        var r = SustainabilityMath.stressMonth(2500, base.net(), 136.16, base.industrySalesIn(),
                80, 50, 9, 20);
        assertTrue(r.intact(0.25, 100, 20), "city intact after the bad month: " + r);
        assertEquals(20, r.endPopulation());
        assertEquals(20, r.endQualifying());
        assertTrue(r.endTreasury() > 1900 && r.endTreasury() < 2500,
                "the month cost real money but the buffer held: " + r.endTreasury());
        assertTrue(r.minTreasury() > 1900, "the treasury never approached the floor: " + r.minTreasury());
        // The vacancies are visible in the trace, and the replacements land.
        assertEquals(19, r.days().get(11).population(), "day 12: the first chair is empty");
        assertEquals(19, r.days().get(13).qualifying(), "day 14: still refilling");
        assertEquals(20, r.days().get(14).population(), "day 15: the replacement lands");
        assertEquals(19, r.days().get(21).population(), "day 22: the second vacancy, mid-disruption");
        assertEquals(20, r.days().get(29).population(), "day 30: whole again");
    }

    @Test void aTownWithoutTheMarginDoesNotSurviveTheSameMonth() {
        // The badly-run day as the base: the same shocks end it. Sustainability is earned.
        var r = SustainabilityMath.stressMonth(2500, -300, 0, 0, 80, 50, 9, 20);
        assertFalse(r.intact(0.25, 100, 20));
        assertTrue(r.endTreasury() < 100, "drained through the flat floor: " + r.endTreasury());
    }

    // ------------------------------------------------------------ runway

    @Test void runwayMath() {
        // 20 citizens, wage 25, 80% spend-back, admin 1: burn = 20 × (5 + 1) = 120/day.
        assertEquals(120, SustainabilityMath.dailyNetBurn(20, 25, 0.80, 1, 0), EPS);
        assertEquals(10, SustainabilityMath.runwayDays(1200, 120));
        assertEquals(0, SustainabilityMath.runwayDays(0, 120));
        // Industry income covering the burn = an infinite runway.
        assertEquals(-10, SustainabilityMath.dailyNetBurn(20, 25, 0.80, 1, 130), EPS);
        assertEquals(Integer.MAX_VALUE, SustainabilityMath.runwayDays(1200, -10));
        assertEquals(Integer.MAX_VALUE, SustainabilityMath.runwayDays(1200, 0));
        // No citizens, no burn.
        assertEquals(Integer.MAX_VALUE, SustainabilityMath.runwayDays(500, SustainabilityMath.dailyNetBurn(0, 25, 0.8, 1, 0)));
    }

    // ------------------------------------------------------------ per-government character

    @Test void governmentCharacterSurvives() {
        assertEquals(1.10, SustainabilityMath.govOutputMult("fascist"), EPS);
        assertEquals(1.10, SustainabilityMath.govOutputMult("technocracy"), EPS);
        assertEquals(1.05, SustainabilityMath.govOutputMult("junta"), EPS);
        assertEquals(0.95, SustainabilityMath.govOutputMult("collective"), EPS);
        assertEquals(0.90, SustainabilityMath.govOutputMult("warband"), EPS);
        assertEquals(1.0, SustainabilityMath.govOutputMult("republic"), EPS);
        assertEquals(1.0, SustainabilityMath.govOutputMult(null), EPS);
        for (String gov : List.of("fascist", "collective", "technocracy", "oligarchy", "republic",
                "monarchy", "feudal", "theocracy", "junta", "warband", "anarchist")) {
            assertFalse(SustainabilityMath.roadOf(gov).isBlank(), gov + " has a named road");
        }
        assertTrue(SustainabilityMath.roadOf("anarchist").contains("no treasury"),
                "the anarchist road is honest: there is no town loop to sustain");
    }
}
