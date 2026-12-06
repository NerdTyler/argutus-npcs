package com.argutus.npcs.logic;
/** Food draw from owner storage. Citizens/workers eat; nobody eats for free. */
public final class FoodMath {
    private FoodMath(){}
    public static double dailyFood(int count, double unitsPerDay, Traits avgTrait){
        return count * unitsPerDay * (avgTrait==null?1.0:avgTrait.foodMult);
    }
    public static int daysOfFood(double stockUnits, double dailyConsumption){
        return dailyConsumption<=0? Integer.MAX_VALUE : (int)Math.floor(stockUnits/dailyConsumption);
    }
    public static boolean hasFoodForToday(double stockUnits, double dailyConsumption){ return stockUnits >= dailyConsumption; }
}
