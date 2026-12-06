package com.argutus.npcs.logic;
/** Daily cost of an NPC: wage scaled by trait + capped level premium, plus upkeep. */
public final class WageMath {
    private WageMath(){}
    public static double levelWageMult(int level, int perkCap){
        int capped=Math.max(1, Math.min(level, perkCap));
        return 1.0 + 0.02*(capped-1); // +2% per effective level, capped
    }
    public static double dailyWage(double baseWage, Traits trait, int level, int perkCap){
        return Math.round(baseWage * trait.wageMult * levelWageMult(level, perkCap) * 100.0)/100.0;
    }
    public static double dailyCitizenCost(double upkeep, Traits trait){ return Math.round(upkeep * trait.wageMult * 100.0)/100.0; }
    public static double totalDailyCost(int workers, int citizens, double avgWorkerWage, double citizenUpkeep){
        return workers*avgWorkerWage + citizens*citizenUpkeep;
    }
    public static boolean canAfford(double treasury, double cost){ return treasury >= cost; }
    public static int daysAffordable(double treasury, double dailyCost){ return dailyCost<=0? Integer.MAX_VALUE : (int)Math.floor(treasury/dailyCost); }
}
