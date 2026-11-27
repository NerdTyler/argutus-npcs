package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class PurseMathTest {
    @Test void spendIsFractionOfIncome(){ assertEquals(20.0, PurseMath.dailySpend(100, 25, 0.80), 0.001); }
    @Test void spendNeverExceedsPurse(){ assertEquals(10.0, PurseMath.dailySpend(10, 25, 0.80), 0.001); }
    @Test void emptyPurseOrNoIncomeSpendsNothing(){ assertEquals(0.0, PurseMath.dailySpend(0, 25, 0.8), 0.001); assertEquals(0.0, PurseMath.dailySpend(50, 0, 0.8), 0.001); }
    @Test void allocationSumsToAmount(){ var s=PurseMath.allocate(20, 40, 35, 25); assertEquals(20.0, s.food()+s.goods()+s.services(), 0.001); assertEquals(8.0, s.food(), 0.001); assertEquals(7.0, s.goods(), 0.001); assertEquals(5.0, s.services(), 0.001); }
    @Test void taxOnlyAboveFloor(){ assertEquals(0.0, PurseMath.weeklyTax(250, 250, 10, 1.0), 0.001); assertEquals(0.0, PurseMath.weeklyTax(100, 250, 10, 1.0), 0.001); assertEquals(25.0, PurseMath.weeklyTax(500, 250, 10, 1.0), 0.001); }
    @Test void taxScalesWithGovernmentMult(){ assertEquals(12.5, PurseMath.weeklyTax(500, 250, 10, 0.5), 0.001); assertEquals(0.0, PurseMath.weeklyTax(500, 250, 10, 0.0), 0.001); }
    @Test void recirculationPercent(){ assertEquals(80.0, PurseMath.recirculationPercent(200, 250), 0.001); assertEquals(0.0, PurseMath.recirculationPercent(10, 0), 0.001); }
    @Test void endOfDayPurseNeverNegative(){ assertEquals(105.0, PurseMath.endOfDayPurse(100, 25, 20, 0), 0.001); assertEquals(0.0, PurseMath.endOfDayPurse(10, 0, 50, 0), 0.001); }
}
