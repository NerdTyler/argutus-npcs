package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class RoadPlannerTest {
    @Test void fascistAvenuesAreWideAndLit(){ var c=RoadPlanner.segmentCost(10,"fascist"); assertEquals(30, c.get("POLISHED_DEEPSLATE")); assertEquals(1, c.get("LANTERN")); }
    @Test void warbandPathsAreNarrowDirt(){ var c=RoadPlanner.segmentCost(16,"warband"); assertEquals(16, c.get("DIRT_PATH")); assertEquals(1, c.get("TORCH")); }
    @Test void emptyRoadCostsNothing(){ assertTrue(RoadPlanner.segmentCost(0,"republic").isEmpty()); }
    @Test void maintenanceScalesWithLength(){ var m=RoadPlanner.maintenance(100, 0.02, 50); assertEquals(2.0, m.moneyPerDay(), 0.001); assertEquals(2, m.materialUnitsPerDay()); }
    @Test void decayStagesProgressAndCap(){ assertEquals(0, RoadPlanner.decayStage(0,7)); assertEquals(1, RoadPlanner.decayStage(7,7)); assertEquals(2, RoadPlanner.decayStage(15,7)); assertEquals(3, RoadPlanner.decayStage(90,7)); }
    @Test void npcBonusOnlyOnRoad(){ assertEquals(10, RoadPlanner.npcEfficiencyBonusPercent(true,10)); assertEquals(0, RoadPlanner.npcEfficiencyBonusPercent(false,10)); }
}
