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

    /**
     * §76 (1.5.39): how much of one edible item the §50 surplus
     * exporter may sell from a town's material chest without
     * breaching the town's food reserve. The town's food POSITION
     * is every edible unit it holds (food chest + material chest —
     * the requisition rails treat both as food stock); a sale is
     * clipped to the headroom above the reserve target, and at or
     * below the target NOTHING sells. (Live incident behind the
     * rule: the exporter sold the fishers' catch out of the
     * material chest while the town sat below its reserve.)
     */
    public static int surplusFoodQty(int positionUnits, int reserveUnits, int requested) {
        if (requested <= 0) return 0;
        int headroom = Math.max(0, positionUnits - Math.max(0, reserveUnits));
        return Math.min(requested, headroom);
    }
}
