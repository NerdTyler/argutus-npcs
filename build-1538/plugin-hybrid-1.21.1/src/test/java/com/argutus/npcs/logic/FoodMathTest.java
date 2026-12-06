package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class FoodMathTest {
    @Test void dailyFoodScales(){ assertEquals(20.0, FoodMath.dailyFood(10,2,Traits.NONE), 0.001); }
    @Test void bigEaterEatsMore(){ assertTrue(FoodMath.dailyFood(10,2,Traits.BIG_EATER) > 20.0); }
    @Test void heartyEatsLess(){ assertTrue(FoodMath.dailyFood(10,2,Traits.HEARTY) < 20.0); }
    @Test void daysOfFoodFloors(){ assertEquals(2, FoodMath.daysOfFood(50,20)); }
    @Test void hasFoodCheck(){ assertTrue(FoodMath.hasFoodForToday(20,20)); assertFalse(FoodMath.hasFoodForToday(19,20)); }
}
