package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §58 inter-town requisition: Tyler's per-government terms table
 * (Amendment 3, 2026-11-29 13:08) with its clamps and the
 * anarchist short-circuit, the §50 surplus definition mirrored
 * (bills + buffer are untouchable), the food buffer analogue,
 * payable quantities under the reserve floor + price, and the
 * deterministic largest-surplus-first supplier order.
 */
class RequisitionMathTest {
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ the government table (Amendment 3)

    @Test
    void tylersRequisitionTableIsTheDefaultLaw() {
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.FREE_FLOW, 0, 10, false), RequisitionMath.defaultPolicy("collective"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 0, 10, false), RequisitionMath.defaultPolicy("fascist"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 0, 10, false), RequisitionMath.defaultPolicy("junta"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 0, 0, false), RequisitionMath.defaultPolicy("warband"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 25, 25, false), RequisitionMath.defaultPolicy("feudal"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 50, 25, false), RequisitionMath.defaultPolicy("monarchy"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.COMMANDED, 0, 25, false), RequisitionMath.defaultPolicy("theocracy"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.MARKET, 100, 40, false), RequisitionMath.defaultPolicy("republic"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.MARKET, 100, 30, false), RequisitionMath.defaultPolicy("oligarchy"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.MARKET, 100, 15, true), RequisitionMath.defaultPolicy("technocracy"));
        assertEquals(new RequisitionMath.Policy(RequisitionMath.Mode.NONE, 0, 0, false), RequisitionMath.defaultPolicy("anarchist"));
        // Unknown governments ride the Amendment-2 MARKET baseline.
        assertEquals(RequisitionMath.FALLBACK, RequisitionMath.defaultPolicy("unknown-gov"));
        assertEquals(RequisitionMath.FALLBACK, RequisitionMath.defaultPolicy(null));
    }

    @Test
    void anarchistShortCircuitsAndEveryOtherRegimeRequisitions() {
        assertFalse(RequisitionMath.requisitionAllowed(RequisitionMath.defaultPolicy("anarchist")));
        for (String gov : new String[]{"collective", "fascist", "junta", "warband", "feudal", "monarchy",
                "theocracy", "republic", "oligarchy", "technocracy"})
            assertTrue(RequisitionMath.requisitionAllowed(RequisitionMath.defaultPolicy(gov)), gov);
    }

    @Test
    void compAndBufferClampAtUse() {
        var wild = new RequisitionMath.Policy(RequisitionMath.Mode.MARKET, 150, 95, false);
        assertEquals(100, RequisitionMath.effectiveCompPct(wild));
        assertEquals(90, RequisitionMath.effectiveBufferPct(wild));
        var negative = new RequisitionMath.Policy(RequisitionMath.Mode.MARKET, -5, -1, false);
        assertEquals(0, RequisitionMath.effectiveCompPct(negative));
        assertEquals(0, RequisitionMath.effectiveBufferPct(negative));
        // In-range values pass through untouched.
        assertEquals(50, RequisitionMath.effectiveCompPct(RequisitionMath.defaultPolicy("monarchy")));
        assertEquals(40, RequisitionMath.effectiveBufferPct(RequisitionMath.defaultPolicy("republic")));
    }

    @Test
    void unitCompScalesThePriceLayerValue() {
        assertEquals(2.0, RequisitionMath.unitComp(2.0, RequisitionMath.defaultPolicy("republic")), EPS);   // full price
        assertEquals(1.0, RequisitionMath.unitComp(2.0, RequisitionMath.defaultPolicy("monarchy")), EPS);   // the crown pays half
        assertEquals(0.5, RequisitionMath.unitComp(2.0, RequisitionMath.defaultPolicy("feudal")), EPS);     // the token render
        assertEquals(0.0, RequisitionMath.unitComp(2.0, RequisitionMath.defaultPolicy("fascist")), EPS);    // duty: nothing
        assertEquals(0.0, RequisitionMath.unitComp(2.0, RequisitionMath.defaultPolicy("collective")), EPS); // socialized: nothing
    }

    @Test
    void surplusProtectsReservedBillsPlusTheBuffer() {
        // 100 on hand, 40 reserved, 25% buffer (10): only 50 can be pulled.
        assertEquals(50, RequisitionMath.surplusAfterBuffer(100, 40, 25));
        // The buffer rounds UP: 41 reserved → buffer 11 (ceil of 10.25).
        assertEquals(48, RequisitionMath.surplusAfterBuffer(100, 41, 25));
        // Nothing reserved: everything is surplus.
        assertEquals(100, RequisitionMath.surplusAfterBuffer(100, 0, 25));
        // Stock at or below the protected line: nothing moves.
        assertEquals(0, RequisitionMath.surplusAfterBuffer(50, 40, 25));
        assertEquals(0, RequisitionMath.surplusAfterBuffer(0, 0, 25));
        // Mirrors §50's TradeMath.surplusQty on the same inputs.
        assertEquals(TradeMath.surplusQty(100, 40, 25), RequisitionMath.surplusAfterBuffer(100, 40, 25));
        assertEquals(TradeMath.surplusQty(77, 13, 25), RequisitionMath.surplusAfterBuffer(77, 13, 25));
    }

    @Test
    void foodSurplusKeepsTheSuppliersOwnThreshold() {
        // 10 citizens, 3-day threshold: the supplier keeps 30; of 45 on hand, 15 can move.
        assertEquals(15, RequisitionMath.foodSurplus(45, 10, 3));
        assertEquals(0, RequisitionMath.foodSurplus(30, 10, 3));
        assertEquals(0, RequisitionMath.foodSurplus(12, 10, 3));
    }

    @Test
    void foodShortfallIsCitizensTimesDaysMinusOnHand() {
        assertEquals(18, RequisitionMath.foodShortfall(10, 3, 12));
        assertEquals(0, RequisitionMath.foodShortfall(10, 3, 30));
        assertEquals(0, RequisitionMath.foodShortfall(0, 3, 0)); // an empty town needs no food
    }

    @Test
    void payableQtyIsBoundedByNeedSurplusAndTheTreasury() {
        assertEquals(10, RequisitionMath.payableQty(10, 50, 1000, 2.0));  // the need binds
        assertEquals(7, RequisitionMath.payableQty(50, 7, 1000, 2.0));    // the surplus binds
        assertEquals(25, RequisitionMath.payableQty(50, 50, 50.0, 2.0));  // the treasury binds: floor(50/2)
        assertEquals(24, RequisitionMath.payableQty(50, 50, 49.9, 2.0));  // whole units only
        assertEquals(0, RequisitionMath.payableQty(50, 50, 0, 2.0));      // nothing above the floor: nothing moves
        assertEquals(0, RequisitionMath.payableQty(50, 50, 1000, 0));     // unpriced goods never move on credit
        assertEquals(0, RequisitionMath.payableQty(0, 50, 1000, 2.0));
    }

    @Test
    void supplierOrderIsLargestSurplusFirstAndDeterministic() {
        var candidates = new ArrayList<>(List.of(
                new RequisitionMath.Supplier("town-b", 10),
                new RequisitionMath.Supplier("town-a", 10),
                new RequisitionMath.Supplier("town-c", 40),
                new RequisitionMath.Supplier("town-d", 3)));
        candidates.sort(RequisitionMath.SUPPLIER_ORDER);
        assertEquals("town-c", candidates.get(0).townKey()); // largest first
        assertEquals("town-a", candidates.get(1).townKey()); // ties break on the key
        assertEquals("town-b", candidates.get(2).townKey());
        assertEquals("town-d", candidates.get(3).townKey());
        // Sorting a differently-ordered copy lands identically.
        var again = new ArrayList<>(List.of(
                new RequisitionMath.Supplier("town-d", 3),
                new RequisitionMath.Supplier("town-c", 40),
                new RequisitionMath.Supplier("town-b", 10),
                new RequisitionMath.Supplier("town-a", 10)));
        again.sort(RequisitionMath.SUPPLIER_ORDER);
        assertTrue(candidates.equals(again));
    }
}
