package com.argutus.npcs.logic;
/** NPC leveling: steepening curve like Core skills; perk power caps, prestige after. */
public final class LevelCurve {
    private LevelCurve(){}
    public static long xpForLevel(int level){ // cumulative XP to REACH level (level>=1)
        if (level<=1) return 0;
        long total=0; for(int l=1;l<level;l++) total += 100L*l; return total;
    }
    public static int levelFromXp(long xp){
        int level=1; while (xpForLevel(level+1) <= xp) level++; return level;
    }
    public static boolean isPrestige(int level, int perkCap){ return level > perkCap; }
    public static int effectiveLevel(int level, int perkCap){ return Math.min(level, perkCap); }
}
