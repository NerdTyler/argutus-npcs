package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §56.3 market-health guardrails: Tyler's policy table AS REVISED
 * by the 2026-11-29 12:54 "fun to the max" ruling (which
 * supersedes the 12:43 table), the universal 25% floor clamp that
 * config cannot lower, technocracy's dynamic cap, the V2 modelled
 * price + its closed-form floor inverse, the global ceiling, the
 * anarchist per-town scope flag, and warband burst pacing.
 */
class MarketPolicyMathTest {
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ the revised table (12:54)

    @Test
    void revisedTableIsTheDefaultLaw() {
        // Discipline unchanged — the contrast is the point.
        // §65 (1.5.23): the fascist/collective cap moved 2 → 4 (SPEC §65.4); the 70% floors stand.
        assertEquals(new MarketPolicyMath.Policy(70, 4, false, false), MarketPolicyMath.defaultPolicy("fascist"));
        assertEquals(new MarketPolicyMath.Policy(70, 4, false, false), MarketPolicyMath.defaultPolicy("collective"));
        // Technocracy: floor 60, cap DYNAMIC.
        assertEquals(new MarketPolicyMath.Policy(60, 0, true, false), MarketPolicyMath.defaultPolicy("technocracy"));
        // The middle band loosened to 50/4.
        assertEquals(new MarketPolicyMath.Policy(50, 4, false, false), MarketPolicyMath.defaultPolicy("junta"));
        assertEquals(new MarketPolicyMath.Policy(50, 4, false, false), MarketPolicyMath.defaultPolicy("monarchy"));
        assertEquals(new MarketPolicyMath.Policy(50, 4, false, false), MarketPolicyMath.defaultPolicy("theocracy"));
        // Feudal 40/5.
        assertEquals(new MarketPolicyMath.Policy(40, 5, false, false), MarketPolicyMath.defaultPolicy("feudal"));
        // The loose end of the spread.
        assertEquals(new MarketPolicyMath.Policy(30, 8, false, false), MarketPolicyMath.defaultPolicy("republic"));
        assertEquals(new MarketPolicyMath.Policy(25, 8, false, false), MarketPolicyMath.defaultPolicy("warband"));
        assertEquals(new MarketPolicyMath.Policy(25, 12, false, false), MarketPolicyMath.defaultPolicy("oligarchy"));
        // Anarchist: 25/8 with the cap applied PER TOWN.
        assertEquals(new MarketPolicyMath.Policy(25, 8, false, true), MarketPolicyMath.defaultPolicy("anarchist"));
        // Unknown governments get the neutral fallback; ids are case-insensitive.
        assertEquals(MarketPolicyMath.FALLBACK, MarketPolicyMath.defaultPolicy("unknown-gov"));
        assertEquals(MarketPolicyMath.defaultPolicy("republic"), MarketPolicyMath.defaultPolicy("REPUBLIC"));
        assertEquals(MarketPolicyMath.FALLBACK, MarketPolicyMath.defaultPolicy(null));
    }

    // ------------------------------------------------------------ the universal clamp

    @Test
    void universalFloorClampIsTwentyFive() {
        assertEquals(25, MarketPolicyMath.UNIVERSAL_FLOOR_PCT);
        // Configured floors below 25 clamp UP to 25 — "dont zero out" is not configurable away.
        assertEquals(25, MarketPolicyMath.effectiveFloorPct(0));
        assertEquals(25, MarketPolicyMath.effectiveFloorPct(10));
        assertEquals(25, MarketPolicyMath.effectiveFloorPct(24));
        assertEquals(25, MarketPolicyMath.effectiveFloorPct(25));
        // Floors at or above the universal line stand as configured.
        assertEquals(50, MarketPolicyMath.effectiveFloorPct(50));
        assertEquals(70, MarketPolicyMath.effectiveFloorPct(new MarketPolicyMath.Policy(70, 2, false, false)));
        assertEquals(25, MarketPolicyMath.effectiveFloorPct(new MarketPolicyMath.Policy(5, 8, false, false)));
        // The floor PRICE clamps the same way: 10% of 2.0 would be 0.2; the law charges 0.5.
        assertEquals(0.5, MarketPolicyMath.floorPrice(2.0, 10), EPS);
        assertEquals(1.4, MarketPolicyMath.floorPrice(2.0, 70), EPS);
    }

    // ------------------------------------------------------------ technocracy dynamic cap

    @Test
    void technocracyCapFloatsWithElasticityClampedThreeToEight() {
        assertEquals(3, MarketPolicyMath.dynamicCapPct(0.0));   // round(2) = 2, clamped up to 3
        assertEquals(3, MarketPolicyMath.dynamicCapPct(0.1));   // round(2.6) = 3
        assertEquals(5, MarketPolicyMath.dynamicCapPct(0.5));   // round(5) = 5
        assertEquals(8, MarketPolicyMath.dynamicCapPct(1.0));   // round(8) = 8
        assertEquals(8, MarketPolicyMath.dynamicCapPct(2.5));   // round(17) clamped down to 8
        var techno = MarketPolicyMath.defaultPolicy("technocracy");
        assertEquals(5, MarketPolicyMath.capPctFor(techno, 0.5));
        // A fixed-cap policy ignores elasticity entirely.
        assertEquals(8, MarketPolicyMath.capPctFor(MarketPolicyMath.defaultPolicy("republic"), 0.5));
    }

    // ------------------------------------------------------------ caps in units

    @Test
    void capUnitsAreFlooredPercentsOfDayStartQuantity() {
        assertEquals(40, MarketPolicyMath.capUnits(MarketPolicyMath.defaultPolicy("fascist"), 1000, 0.5)); // §65: cap 4%
        assertEquals(120, MarketPolicyMath.capUnits(MarketPolicyMath.defaultPolicy("oligarchy"), 1000, 0.5));
        assertEquals(50, MarketPolicyMath.capUnits(MarketPolicyMath.defaultPolicy("technocracy"), 1000, 0.5));
        assertEquals(0, MarketPolicyMath.capUnits(MarketPolicyMath.defaultPolicy("republic"), 0, 0.5));
        // The global ceiling: 15% of day-start, all factions combined.
        assertEquals(150, MarketPolicyMath.globalCapUnits(1000, MarketPolicyMath.DEFAULT_GLOBAL_CAP_PCT));
        assertEquals(15, MarketPolicyMath.DEFAULT_GLOBAL_CAP_PCT);
    }

    // ------------------------------------------------------------ the V2 anchor + floor inverse

    @Test
    void modelledPriceFollowsTheV2Anchor() {
        // P=2, Q=100, e=1: selling 100 halves the price; selling 300 quarters it.
        assertEquals(2.0, MarketPolicyMath.modelledPrice(2.0, 100, 0, 1.0), EPS);
        assertEquals(1.0, MarketPolicyMath.modelledPrice(2.0, 100, 100, 1.0), EPS);
        assertEquals(0.5, MarketPolicyMath.modelledPrice(2.0, 100, 300, 1.0), EPS);
        // Zero elasticity: the price never moves.
        assertEquals(2.0, MarketPolicyMath.modelledPrice(2.0, 100, 10_000, 0.0), EPS);
    }

    @Test
    void maxSellableForFloorIsTheExactInverse() {
        // Floor 25% of P=2 is 0.5; with Q=100, e=1 the price reaches 0.5 at s=300.
        assertEquals(300, MarketPolicyMath.maxSellableForFloor(2.0, 100, 0, 1.0, 25));
        // Already sold 100: 200 of headroom remain.
        assertEquals(200, MarketPolicyMath.maxSellableForFloor(2.0, 100, 100, 1.0, 25));
        // Past the floor already: nothing more may sell.
        assertEquals(0, MarketPolicyMath.maxSellableForFloor(2.0, 100, 400, 1.0, 25));
        // The modelled price at the boundary never breaches the floor.
        int x = MarketPolicyMath.maxSellableForFloor(2.0, 100, 0, 1.0, 25);
        assertTrue(MarketPolicyMath.modelledPrice(2.0, 100, x, 1.0) >= 0.5 - EPS);
        assertTrue(MarketPolicyMath.modelledPrice(2.0, 100, x + 1, 1.0) < 0.5 + EPS);
        // A floor at/above the day-start price forbids all sales; a sub-25 config floor clamps to 25 first.
        assertEquals(0, MarketPolicyMath.maxSellableForFloor(2.0, 100, 0, 1.0, 100));
        assertEquals(300, MarketPolicyMath.maxSellableForFloor(2.0, 100, 0, 1.0, 5));
        // No elasticity: the floor never binds.
        assertEquals(Integer.MAX_VALUE, MarketPolicyMath.maxSellableForFloor(2.0, 100, 0, 0.0, 25));
    }

    @Test
    void looseGovernmentCanCrashSeventyFivePercentInADay() {
        // Tyler's 12:54 scenario: a warband (floor 25) selling into Q=1000, e=1
        // may push the modelled price to exactly a quarter of day-start — no further.
        int x = MarketPolicyMath.maxSellableForFloor(4.0, 1000, 0, 1.0, 25);
        assertEquals(3000, x);
        assertEquals(1.0, MarketPolicyMath.modelledPrice(4.0, 1000, x, 1.0), EPS);
        // A fascist (floor 70) stops far earlier on the same item.
        int f = MarketPolicyMath.maxSellableForFloor(4.0, 1000, 0, 1.0, 70);
        assertTrue(f < x);
        assertTrue(MarketPolicyMath.modelledPrice(4.0, 1000, f, 1.0) >= 2.8 - EPS);
    }

    // ------------------------------------------------------------ the combined verdict

    @Test
    void allowedQtyIsTheMinimumOfEveryBound() {
        var republic = MarketPolicyMath.defaultPolicy("republic"); // cap 8% of 1000 = 80
        // Stock binds.
        assertEquals(10, MarketPolicyMath.allowedQty(republic, 10, 1000, 0, 0, 15, 2.0, 0.0));
        // Scope cap binds (80 total, 30 already sold by this faction).
        assertEquals(50, MarketPolicyMath.allowedQty(republic, 500, 1000, 30, 30, 15, 2.0, 0.0));
        // Global ceiling binds (150 total, 140 already sold server-wide).
        assertEquals(10, MarketPolicyMath.allowedQty(republic, 500, 1000, 0, 140, 15, 2.0, 0.0));
        // Floor binds: e=1, floor 30% of 2.0 = 0.6 → headroom = 1000×(2/0.6) − 1000 − sold.
        var fascist = MarketPolicyMath.defaultPolicy("fascist"); // floor 70 → headroom at s=0: 1000×(1/0.7)−1000 = 428
        assertEquals(428, MarketPolicyMath.maxSellableForFloor(2.0, 1000, 0, 1.0, 70));
        assertEquals(40, MarketPolicyMath.allowedQty(fascist, 500, 1000, 0, 0, 15, 2.0, 1.0)); // its 4% cap binds first (§65; was 2% → 20)
        // Nothing on hand, nothing allowed.
        assertEquals(0, MarketPolicyMath.allowedQty(republic, 0, 1000, 0, 0, 15, 2.0, 0.0));
    }

    // ------------------------------------------------------------ warband pacing

    @Test
    void warbandSellsOnlyAtFourAndSixteen() {
        assertTrue(MarketPolicyMath.slotAllowed("warband", 4));
        assertTrue(MarketPolicyMath.slotAllowed("warband", 16));
        assertFalse(MarketPolicyMath.slotAllowed("warband", 10));
        assertFalse(MarketPolicyMath.slotAllowed("warband", 22));
        assertFalse(MarketPolicyMath.slotAllowed("WARBAND", 12));
        // Everyone else sells at any pass.
        assertTrue(MarketPolicyMath.slotAllowed("republic", 10));
        assertTrue(MarketPolicyMath.slotAllowed("fascist", 22));
        assertTrue(MarketPolicyMath.slotAllowed(null, 10));
    }
}
