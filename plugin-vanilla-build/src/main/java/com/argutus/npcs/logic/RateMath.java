package com.argutus.npcs.logic;
/** Worker output rate: a locked fraction of a player's rate, trait + capped level only. */
public final class RateMath {
    private RateMath(){}
    public static double levelBonus(int level, int perkCap, double maxBonus){
        int capped=Math.max(1, Math.min(level, perkCap));
        if (perkCap<=1) return maxBonus;
        return maxBonus * (capped-1.0)/(perkCap-1.0);
    }
    public static double effectiveRate(double playerRatePerHour, double fraction, Traits trait, int level, int perkCap, double maxBonus){
        double r = playerRatePerHour * fraction * trait.rateMult * (1.0 + levelBonus(level, perkCap, maxBonus));
        return Math.min(r, playerRatePerHour * 0.50); // absolute ceiling: never half a player, even stacked
    }
    public static double expectedOutput(double playerRatePerHour, double fraction, Traits trait, int level, int perkCap, double maxBonus, double hours){
        return effectiveRate(playerRatePerHour, fraction, trait, level, perkCap, maxBonus) * hours;
    }
}
