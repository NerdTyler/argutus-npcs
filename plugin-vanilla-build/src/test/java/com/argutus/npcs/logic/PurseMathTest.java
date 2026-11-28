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
    // --- Audit A-4 (1.3.2): every spend share is credited; the day conserves to the cent. ---
    @Test void spendRoutesEveryShareSomewhere(){
        var split = PurseMath.allocate(8.0, 40, 35, 25); // wage 10, spend 80%
        var route = PurseMath.route(split, true);
        assertEquals(2.0, route.servicesToOwner(), 0.001);
        assertEquals(3.2, route.foodToFoodStore(), 0.001);
        assertEquals(2.8, route.goodsToFactionTreasury(), 0.001);
        assertEquals(0.0, route.goodsToOwnerFallback(), 0.001);
        assertEquals(8.0, route.total(), 0.001); // nothing deleted
    }
    @Test void goodsFallBackToOwnerWithoutFactionMarket(){
        var route = PurseMath.route(PurseMath.allocate(8.0, 40, 35, 25), false);
        assertEquals(0.0, route.goodsToFactionTreasury(), 0.001);
        assertEquals(2.8, route.goodsToOwnerFallback(), 0.001);
        assertEquals(8.0, route.total(), 0.001);
    }
    @Test void paidFedCitizenDayConservesToTheCent(){
        double wage = 10.0, adminFee = 1.0; // citizens.daily-wage / citizens.admin-fee-per-day defaults
        double spend = PurseMath.dailySpend(wage, wage, 0.80);
        var route = PurseMath.route(PurseMath.allocate(spend, 40, 35, 25), true);
        double retention = wage - spend; // what the citizen keeps of the wage
        assertEquals(2.0, retention, 0.001);
        // owner outflow (wage + admin sink) == retention + services + food + goods + admin sink
        assertTrue(PurseMath.dayConserves(wage, adminFee, retention, route),
                "wage outflow must equal retention + all routed credits + named sinks, to the cent");
        assertTrue(PurseMath.dayConserves(wage, adminFee, retention, PurseMath.route(PurseMath.allocate(spend, 40, 35, 25), false)));
    }
    @Test void endOfDayPurseNeverNegative(){ assertEquals(105.0, PurseMath.endOfDayPurse(100, 25, 20, 0), 0.001); assertEquals(0.0, PurseMath.endOfDayPurse(10, 0, 50, 0), 0.001); }
}
