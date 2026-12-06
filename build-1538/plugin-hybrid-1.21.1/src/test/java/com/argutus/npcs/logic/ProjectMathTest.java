package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProjectMathTest {

    @Test void r20ConcurrencyScalesByTier() {
        assertEquals(1, ProjectMath.maxConcurrent("HAMLET", 1, 2, 3));
        assertEquals(2, ProjectMath.maxConcurrent("TOWN", 1, 2, 3));
        assertEquals(3, ProjectMath.maxConcurrent("CITY", 1, 2, 3));
        assertEquals(0, ProjectMath.maxConcurrent("NONE", 1, 2, 3));
    }

    @Test void r7GreatWorkIsTenTimesCathedral() {
        var cath = ProjectMath.stageBill(ProjectMath.Type.CATHEDRAL, 0, "monarchy", 10);
        var gw = ProjectMath.stageBill(ProjectMath.Type.GREAT_WORK, 0, "monarchy", 10);
        assertEquals(cath.get("STONE_BRICKS") * 10, gw.get("STONE_BRICKS"));
        assertEquals(6, ProjectMath.Type.GREAT_WORK.stages);
    }

    @Test void anarchistsRaiseNoCathedralOrPalace() {
        assertFalse(ProjectMath.typeAvailableFor(ProjectMath.Type.CATHEDRAL, "anarchist"));
        assertFalse(ProjectMath.typeAvailableFor(ProjectMath.Type.FACTION_HALL, "anarchist"));
        assertTrue(ProjectMath.typeAvailableFor(ProjectMath.Type.INTER_CLAIM_ROAD, "anarchist"));
        assertTrue(ProjectMath.typeAvailableFor(ProjectMath.Type.CATHEDRAL, "theocracy"));
    }

    @Test void warbandWallsAreTimberHeavy() {
        var bill = ProjectMath.stageBill(ProjectMath.Type.WALLS, 0, "warband", 10);
        assertTrue(bill.containsKey("OAK_LOG"));
        assertFalse(bill.containsKey("STONE_BRICKS"));
    }

    @Test void workforcePrioritySurvivalThenFloorThenProjects() {
        // 10 citizens, survival 2, floor 60% -> pool = 10 - max(2,6) = 4
        var alloc = ProjectMath.allocate(10, 2, 60, List.of("a", "b"), List.of(3, 3));
        assertEquals(3, alloc.get("a"));
        assertEquals(1, alloc.get("b"));
        // Floor starves projects entirely in a tiny hamlet.
        var none = ProjectMath.allocate(5, 1, 60, List.of("a"), List.of(4));
        assertEquals(2, none.get("a")); // 5 - max(1,3) = 2
    }

    @Test void jointSplitDefaultsEvenAndHonorsShares() {
        var even = ProjectMath.splitBill(100, List.of("x", "y"), Map.of());
        assertEquals(50.0, even.get("x")); assertEquals(50.0, even.get("y"));
        var custom = ProjectMath.splitBill(100, List.of("x", "y"), Map.of("x", 0.75));
        assertEquals(75.0, custom.get("x")); assertEquals(25.0, custom.get("y"));
    }

    @Test void salvageAndRepairFractions() {
        assertEquals(50.0, ProjectMath.salvageValue(100, 0.5));
        assertEquals(25.0, ProjectMath.repairBill(50, 0.5));
    }

    @Test void adoptionCreditNeedsSameTypeAndGeometry() {
        assertEquals(2, ProjectMath.adoptionCredit(ProjectMath.Type.WALLS, 2, ProjectMath.Type.WALLS, true));
        assertEquals(0, ProjectMath.adoptionCredit(ProjectMath.Type.WALLS, 2, ProjectMath.Type.CATHEDRAL, true));
        assertEquals(0, ProjectMath.adoptionCredit(ProjectMath.Type.WALLS, 2, ProjectMath.Type.WALLS, false));
    }

    @Test void r26RoadSpeedMemberCompletedUndamagedOnly() {
        assertTrue(ProjectMath.roadSpeedApplies(true, true, true, false, true));
        assertFalse(ProjectMath.roadSpeedApplies(true, false, true, false, true));  // non-member
        assertFalse(ProjectMath.roadSpeedApplies(true, true, false, false, true));  // incomplete
        assertFalse(ProjectMath.roadSpeedApplies(true, true, true, true, true));    // war-damaged
        assertFalse(ProjectMath.roadSpeedApplies(false, true, true, false, true));  // master gate off
    }

    @Test void oneStagePerCycleSurplusNeverBanks() {
        double size = ProjectMath.stageSize(ProjectMath.Type.CATHEDRAL, 0, 1.0);
        double p = ProjectMath.progressAfterCycle(0, 1000, 0.28, size);
        assertEquals(size, p); // capped at the stage — surplus is gone by construction
        assertTrue(ProjectMath.stageCompletes(p, size));
    }

    @Test void typeParsing() {
        assertEquals(ProjectMath.Type.GREAT_WORK, ProjectMath.Type.parse("great work"));
        assertEquals(ProjectMath.Type.INTER_CLAIM_ROAD, ProjectMath.Type.parse("highway"));
        assertNull(ProjectMath.Type.parse("castle"));
    }
}
