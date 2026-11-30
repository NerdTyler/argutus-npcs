package com.argutus.npcs.store;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §52 property books: unit creation (idempotent), escrow
 * accounting (draw-before-treasury, refund on failed post, no
 * double-spend), position formation, annexation remap, and
 * dissolution refunds.
 */
class PropertyDataTest {
    private static final double EPS = 1e-9;

    private static Map<String, Object> houseProject() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", "proj-1");
        p.put("template", "CITIZEN_HOUSE");
        p.put("town-id", "town-9");
        p.put("faction-id", "fac-1");
        p.put("state", "COMPLETE");
        return p;
    }

    @Test
    void unitsAreCreatedOncePerHouseProject() {
        List<Map<String, Object>> units = new ArrayList<>();
        assertEquals(2, PropertyData.createUnits(units, houseProject()));
        assertEquals(0, PropertyData.createUnits(units, houseProject())); // completion + backfill may both call
        assertEquals(2, units.size());
        assertEquals("proj-1#0", PropertyData.unitId(units.get(0)));
        assertEquals("TOWN", units.get(0).get("ownerType"));
        // Non-house templates create nothing.
        Map<String, Object> bakery = houseProject();
        bakery.put("id", "proj-2");
        bakery.put("template", "BAKERY");
        assertEquals(0, PropertyData.createUnits(units, bakery));
    }

    @Test
    void escrowAccountingDrawRefundNoDoubleSpend() {
        List<Map<String, Object>> escrows = new ArrayList<>();
        var e = PropertyData.escrowFor(escrows, "town-9", "CITIZEN_HOUSE", "fac-1", true);
        PropertyData.escrowContribute(e, "player-a", 100);
        PropertyData.escrowContribute(e, "player-b", 50);
        assertEquals(150, PropertyData.escrowBalance(e), EPS);
        assertEquals(150, PropertyData.escrowTotal(e), EPS);
        // Draw-first: a 120 contract draws 120 of escrow; the treasury owes nothing.
        assertEquals(120, PropertyData.escrowDraw(e, 120), EPS);
        assertEquals(30, PropertyData.escrowBalance(e), EPS);
        // A failed post refunds the draw in full — the same money can fund the retry (no double-spend, no loss).
        PropertyData.escrowRefundDraw(e, 120);
        assertEquals(150, PropertyData.escrowBalance(e), EPS);
        assertEquals(120, PropertyData.escrowDraw(e, 120), EPS);
        // Gross total never moves on draws: position fractions price off contributions, not the residue.
        assertEquals(150, PropertyData.escrowTotal(e), EPS);
    }

    @Test
    void positionsFormFromContributionsAtCompletion() {
        List<Map<String, Object>> escrows = new ArrayList<>();
        var e = PropertyData.escrowFor(escrows, "town-9", "CITIZEN_HOUSE", "fac-1", true);
        PropertyData.escrowContribute(e, "player-a", 100);
        PropertyData.escrowContribute(e, "player-b", 50);
        List<Map<String, Object>> positions = new ArrayList<>();
        assertEquals(2, PropertyData.formPositions(positions, e, "proj-1", 300));
        assertEquals(0, PropertyData.formPositions(positions, e, "proj-1", 300)); // idempotent
        var a = positions.get(0);
        assertEquals(100, PropertyData.posDouble(a, "principal"), EPS);
        assertEquals(150, PropertyData.posDouble(a, "totalContributed"), EPS);
        assertEquals(300, PropertyData.posDouble(a, "target"), EPS);
    }

    @Test
    void annexationRemapsEveryBook() {
        List<Map<String, Object>> units = new ArrayList<>();
        PropertyData.createUnits(units, houseProject());
        List<Map<String, Object>> escrows = new ArrayList<>();
        PropertyData.escrowFor(escrows, "town-9", "CITIZEN_HOUSE", "fac-1", true);
        List<Map<String, Object>> positions = new ArrayList<>();
        positions.add(new LinkedHashMap<>(Map.of("playerId", "p", "projectId", "proj-1", "townId", "town-9", "factionId", "fac-1")));
        // An annexed capital gets a NEW town id: everything follows.
        PropertyData.remapTown(units, escrows, positions, "town-9", "town-42", "fac-2");
        assertEquals("town-42", units.get(0).get("townId"));
        assertEquals("fac-2", units.get(0).get("factionId"));
        assertEquals("town-42", escrows.get(0).get("townId"));
        assertEquals("town-42", positions.get(0).get("townId"));
        // A non-capital annexation keeps the id: only the faction moves.
        PropertyData.remapTown(units, escrows, positions, "town-42", "town-42", "fac-3");
        assertEquals("town-42", units.get(0).get("townId"));
        assertEquals("fac-3", units.get(0).get("factionId"));
    }

    @Test
    void dissolutionRefundsTheBalanceProRata() {
        List<Map<String, Object>> escrows = new ArrayList<>();
        var e = PropertyData.escrowFor(escrows, "town-9", "CITIZEN_HOUSE", "fac-1", true);
        PropertyData.escrowContribute(e, "player-a", 100);
        PropertyData.escrowContribute(e, "player-b", 50);
        PropertyData.escrowDraw(e, 90); // 60 remains unspent
        Map<String, Double> refunds = PropertyData.escrowDissolveRefunds(e);
        assertEquals(40, refunds.get("player-a"), EPS); // 60 × 100/150
        assertEquals(20, refunds.get("player-b"), EPS);
        assertEquals(0, PropertyData.escrowBalance(e), EPS);
        assertTrue(PropertyData.escrowDissolveRefunds(e).isEmpty()); // a second dissolve pays nothing
    }
}
