package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 ship tests: the asset bill, capacity, port fees through the shared toll family, storms, blockades. */
class ShipMathTest {

    @Test void shipBillsByTier() {
        var t1 = ShipMath.shipBill(1);
        assertEquals(120, t1.get("OAK_PLANKS"));
        assertEquals(10, t1.get("IRON_INGOT"));
        assertEquals(16, t1.get("WHITE_WOOL"));
        var t2 = ShipMath.shipBill(2);
        assertEquals(260, t2.get("OAK_PLANKS"));
        assertEquals(32, t2.get("IRON_INGOT")); // more than double the iron
        assertEquals(36, t2.get("WHITE_WOOL"));
        var t3 = ShipMath.shipBill(3);
        assertEquals(420, t3.get("OAK_PLANKS"));
        assertEquals(64, t3.get("IRON_INGOT"));
        assertEquals(8, t3.get("IRON_BLOCK")); // armed tier carries iron reinforcement
        assertEquals(t1, ShipMath.shipBill(0)); // tiers clamp into 1..3
        assertEquals(t3, ShipMath.shipBill(9));
    }

    @Test void shipCapacity() {
        assertEquals(64, ShipMath.shipCapacity(1));
        assertEquals(160, ShipMath.shipCapacity(2));
        assertEquals(320, ShipMath.shipCapacity(3));
    }

    @Test void portFeeIsAShipToll() {
        // port fees run through TransportMath.toll with Mode.SHIP: cap 1.25x at grade 3
        assertEquals(12.5, ShipMath.portFee(999, 10, 3, TransportMath.Relation.NEUTRAL), 0.001);
        assertEquals(0.0, ShipMath.portFee(10, 10, 3, TransportMath.Relation.MEMBER), 0.001);
        assertEquals(ShipMath.portFee(8, 10, 2, TransportMath.Relation.ALLY),
                TransportMath.toll(8, TransportMath.Mode.SHIP, 10, 2, TransportMath.Relation.ALLY), 0.001);
    }

    @Test void stormsAndBlockades() {
        assertEquals(1.6, ShipMath.stormDangerMultiplier(true), 0.001);
        assertEquals(1.0, ShipMath.stormDangerMultiplier(false), 0.001);
        assertEquals(0.0, ShipMath.blockadeEffectiveness(0, 0), 0.001); // no ships, no blockade
        assertEquals(0.4, ShipMath.blockadeEffectiveness(1, 0), 0.001);
        assertEquals(0.64, ShipMath.blockadeEffectiveness(2, 0), 0.001);
        assertTrue(ShipMath.blockadeEffectiveness(3, 0) > ShipMath.blockadeEffectiveness(2, 0));
        assertEquals(0.24, ShipMath.blockadeEffectiveness(1, 10), 0.001); // port guards break it up
        assertTrue(ShipMath.blockadeEffectiveness(10, 0) <= 0.95);
    }
}
