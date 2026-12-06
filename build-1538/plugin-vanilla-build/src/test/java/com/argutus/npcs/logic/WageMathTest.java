package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class WageMathTest {
    @Test void baseWageNoTrait(){ assertEquals(25.0, WageMath.dailyWage(25, Traits.NONE, 1, 10), 0.001); }
    @Test void strongCostsMore(){ assertTrue(WageMath.dailyWage(25, Traits.STRONG, 1, 10) > 25.0); }
    @Test void lazyCostsLess(){ assertTrue(WageMath.dailyWage(25, Traits.LAZY, 1, 10) < 25.0); }
    @Test void levelPremiumCaps(){ assertEquals(WageMath.dailyWage(25, Traits.NONE, 10, 10), WageMath.dailyWage(25, Traits.NONE, 99, 10), 0.001); }
    @Test void daysAffordableFloors(){ assertEquals(4, WageMath.daysAffordable(100, 25)); assertEquals(3, WageMath.daysAffordable(99, 25)); }
    @Test void cannotAfford(){ assertFalse(WageMath.canAfford(10, 25)); assertTrue(WageMath.canAfford(25, 25)); }
    @Test void citizenCostTraitScaled(){ assertEquals(5.0, WageMath.dailyCitizenCost(5, Traits.NONE), 0.001); }
    @Test void totalDailyCostSums(){ assertEquals(60.0, WageMath.totalDailyCost(2, 2, 25, 5), 0.001); }
}
