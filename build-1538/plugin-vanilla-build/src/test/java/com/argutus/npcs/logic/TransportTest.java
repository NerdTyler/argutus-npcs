package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 8 transport tests: the locked numbers ladder, toll math, bridge spans, upgrade delta bills, infra-request math. */
class TransportTest {

    @Test void ladderOrdering() {
        var road = TransportMath.Mode.ROAD; var bridge = TransportMath.Mode.BRIDGE;
        var tunnel = TransportMath.Mode.TUNNEL; var subway = TransportMath.Mode.SUBWAY;
        // cost: road < bridge < tunnel < subway
        assertTrue(TransportMath.buildCostMultiplier(road) < TransportMath.buildCostMultiplier(bridge));
        assertTrue(TransportMath.buildCostMultiplier(bridge) < TransportMath.buildCostMultiplier(tunnel));
        assertTrue(TransportMath.buildCostMultiplier(tunnel) < TransportMath.buildCostMultiplier(subway));
        assertEquals(1.0, TransportMath.buildCostMultiplier(road), 0.001);
        assertEquals(2.0, TransportMath.buildCostMultiplier(bridge), 0.001);
        assertEquals(3.0, TransportMath.buildCostMultiplier(tunnel), 0.001);
        assertEquals(6.0, TransportMath.buildCostMultiplier(subway), 0.001);
        // safety (lower = safer): subway < tunnel < bridge < road
        assertTrue(TransportMath.safetyFactor(subway) < TransportMath.safetyFactor(tunnel));
        assertTrue(TransportMath.safetyFactor(tunnel) < TransportMath.safetyFactor(bridge));
        assertTrue(TransportMath.safetyFactor(bridge) < TransportMath.safetyFactor(road));
        // caps follow cost
        assertEquals(1.5, TransportMath.fareCapMultiplier(bridge), 0.001);
        assertEquals(3.0, TransportMath.fareCapMultiplier(subway), 0.001);
        // maintenance: premium is earned
        assertEquals(1.25, TransportMath.maintenanceMultiplier(bridge), 0.001);
        assertEquals(2.5, TransportMath.maintenanceMultiplier(subway), 0.001);
    }

    @Test void shipJoinsTheLadder() {
        var ship = TransportMath.Mode.SHIP;
        // cost ladder with ship slotted in: ROAD 1.0 < SHIP 1.5 < BRIDGE 2.0 < TUNNEL 3.0 < SUBWAY 6.0
        assertEquals(1.5, TransportMath.buildCostMultiplier(ship), 0.001);
        assertTrue(TransportMath.buildCostMultiplier(TransportMath.Mode.ROAD) < TransportMath.buildCostMultiplier(ship));
        assertTrue(TransportMath.buildCostMultiplier(ship) < TransportMath.buildCostMultiplier(TransportMath.Mode.BRIDGE));
        // safety ladder: SUBWAY 0.1 < TUNNEL 0.35 < SHIP 0.5 < BRIDGE 0.7 < ROAD 1.0
        assertEquals(0.5, TransportMath.safetyFactor(ship), 0.001);
        assertTrue(TransportMath.safetyFactor(TransportMath.Mode.TUNNEL) < TransportMath.safetyFactor(ship));
        assertTrue(TransportMath.safetyFactor(ship) < TransportMath.safetyFactor(TransportMath.Mode.BRIDGE));
        // fare cap 1.25x, maintenance 1.5x (tunnel-grade upkeep on a wooden asset)
        assertEquals(1.25, TransportMath.fareCapMultiplier(ship), 0.001);
        assertEquals(1.5, TransportMath.maintenanceMultiplier(ship), 0.001);
        assertEquals(12.5, TransportMath.maxFare(ship, 10, 3), 0.001);
        // toll() handles SHIP through the shared family (port fees)
        assertEquals(12.5, TransportMath.toll(999, ship, 10, 3, TransportMath.Relation.NEUTRAL), 0.001);
        assertEquals(0, TransportMath.toll(10, ship, 10, 3, TransportMath.Relation.MEMBER), 0.001);
        // routing preference: ship sits between road and bridge at equal fare
        assertTrue(TransportMath.routeScore(ship, 10) > TransportMath.routeScore(TransportMath.Mode.ROAD, 10));
        assertTrue(TransportMath.routeScore(TransportMath.Mode.BRIDGE, 10) > TransportMath.routeScore(ship, 10));
    }

    @Test void fareCapsPerModeAndGrade() {
        double base = 10;
        assertEquals(10, TransportMath.maxFare(TransportMath.Mode.ROAD, base, 3), 0.001);
        assertEquals(20, TransportMath.maxFare(TransportMath.Mode.TUNNEL, base, 3), 0.001);
        assertEquals(30, TransportMath.maxFare(TransportMath.Mode.SUBWAY, base, 3), 0.001);
        // a decayed tunnel (grade 0) can't charge top prices: cap x grade factor 0.25
        assertEquals(5, TransportMath.maxFare(TransportMath.Mode.TUNNEL, base, 0), 0.001);
        assertTrue(TransportMath.maxFare(TransportMath.Mode.TUNNEL, base, 0) < TransportMath.maxFare(TransportMath.Mode.ROAD, base, 3));
    }

    @Test void tollRelationsAndSplit() {
        var road = TransportMath.Mode.ROAD;
        assertEquals(0, TransportMath.toll(10, road, 10, 3, TransportMath.Relation.MEMBER), 0.001);
        assertEquals(5, TransportMath.toll(10, road, 10, 3, TransportMath.Relation.ALLY), 0.001);
        assertEquals(10, TransportMath.toll(10, road, 10, 3, TransportMath.Relation.NEUTRAL), 0.001);
        assertEquals(30, TransportMath.toll(10, road, 10, 3, TransportMath.Relation.ENEMY), 0.001);
        // owner rate above the cap is clamped
        assertEquals(10, TransportMath.toll(999, road, 10, 3, TransportMath.Relation.NEUTRAL), 0.001);
        var split = TransportMath.split(100, true, 0.6);
        assertEquals(60, split[0], 0.001);
        assertEquals(40, split[1], 0.001);
        var self = TransportMath.split(100, false, 0.6);
        assertEquals(0, self[0], 0.001);
        assertEquals(100, self[1], 0.001);
    }

    @Test void routingPrefersSaferAtEqualFare() {
        assertTrue(TransportMath.routeScore(TransportMath.Mode.SUBWAY, 10) > TransportMath.routeScore(TransportMath.Mode.TUNNEL, 10));
        assertTrue(TransportMath.routeScore(TransportMath.Mode.TUNNEL, 10) > TransportMath.routeScore(TransportMath.Mode.BRIDGE, 10));
        assertTrue(TransportMath.routeScore(TransportMath.Mode.BRIDGE, 10) > TransportMath.routeScore(TransportMath.Mode.ROAD, 10));
        // but a wildly expensive subway loses to a cheap road
        assertTrue(TransportMath.routeScore(TransportMath.Mode.ROAD, 1) > TransportMath.routeScore(TransportMath.Mode.SUBWAY, 5000));
    }

    @Test void bridgeSpansAndPylons() {
        assertEquals(8, TransportMath.maxUnsupportedSpan(TransportMath.BridgeTier.WOOD));
        assertEquals(16, TransportMath.maxUnsupportedSpan(TransportMath.BridgeTier.STONE));
        assertEquals(32, TransportMath.maxUnsupportedSpan(TransportMath.BridgeTier.IRON));
        assertEquals(0, TransportMath.pylonsNeeded(8, TransportMath.BridgeTier.WOOD));
        assertEquals(1, TransportMath.pylonsNeeded(9, TransportMath.BridgeTier.WOOD));
        assertEquals(2, TransportMath.pylonsNeeded(24, TransportMath.BridgeTier.WOOD));
        assertEquals(0, TransportMath.pylonsNeeded(24, TransportMath.BridgeTier.IRON));
        var bill = TransportMath.bridgeBill(20, TransportMath.BridgeTier.STONE, 6, "STONE_BRICKS");
        assertEquals(84, bill.get("STONE_BRICKS")); // deck 60 (20x3) + 1 pylon x 6 deep x 4 = 24, merged not overwritten
        assertTrue(TransportMath.tunnelSpoil(10, 2, 3) == 60);
    }

    @Test void upgradeDeltaBills() {
        // widening pays only the added width
        var widen = UpgradeMath.roadWidenBill(10, 1, 3, "GRAVEL");
        assertEquals(20, widen.get("GRAVEL"));
        assertTrue(UpgradeMath.roadWidenBill(10, 2, 2, "GRAVEL").isEmpty());
        // conversion never re-pays the bore: no STONE_BRICKS lining beyond stations, rails present
        var conv = UpgradeMath.tunnelToSubwayBill(80, 2);
        assertTrue(conv.containsKey("RAIL"));
        assertEquals(80, conv.get("RAIL"));
        assertEquals(240, conv.get("STONE_BRICKS")); // 2 stations x 120, not the tunnel lining
        assertEquals(1, UpgradeMath.gradeDuringWorks(2));
        assertEquals(0, UpgradeMath.gradeDuringWorks(0));
        assertTrue(UpgradeMath.extensionInheritsOperator());
    }

    @Test void infraRequestMath() {
        assertEquals(700, UpgradeMath.escrowRefund(1000, 300), 0.001);
        assertEquals(0, UpgradeMath.escrowRefund(100, 300), 0.001);
        var share = UpgradeMath.costShare(1000, 100); // default: requester pays the extension bill
        assertEquals(1000, share[0], 0.001);
        assertEquals(0, share[1], 0.001);
        var half = UpgradeMath.costShare(1000, 50);
        assertEquals(500, half[0], 0.001);
        assertEquals(500, half[1], 0.001);
        var fares = UpgradeMath.fareSplit(200, 50); // default 50/50 on the new segment
        assertEquals(100, fares[0], 0.001);
        assertEquals(100, fares[1], 0.001);
        // transit refund pro-rata; war closure owes nothing
        assertEquals(250, UpgradeMath.transitRefund(500, 1000, 500), 0.001);
        assertEquals(0, UpgradeMath.transitRefundOnWarClosure(500, 1000, 500), 0.001);
    }

    @Test void festivalAndVeterans() {
        assertEquals("Parade Day", FestivalCalendar.signatureObservance("fascist"));
        assertEquals("Un-Festival", FestivalCalendar.signatureObservance("anarchist"));
        assertEquals("Lord's Banquet", FestivalCalendar.signatureObservance("feudal"));
        assertEquals("", FestivalCalendar.signatureObservance("unknown"));
        assertTrue(FestivalCalendar.isMarketDay(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SATURDAY));
        assertEquals("the Elder", FestivalCalendar.veteranTitle(14, 14, 30));
        assertEquals("the Ancient", FestivalCalendar.veteranTitle(31, 14, 30));
        assertEquals("", FestivalCalendar.veteranTitle(3, 14, 30));
    }
}
