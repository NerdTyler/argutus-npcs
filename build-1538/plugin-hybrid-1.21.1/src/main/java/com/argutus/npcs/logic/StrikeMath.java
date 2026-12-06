package com.argutus.npcs.logic;
import com.argutus.npcs.model.NpcState;
/** Unpaid progression: warning -> strike -> quit. LOYAL grants +1 grace day (Traits). */
public final class StrikeMath {
    private StrikeMath(){}
    public static NpcState stateForUnpaidDays(int unpaidDays, int warnAt, int strikeAt, int quitAt, Traits trait){
        int grace = trait==null?0:trait.strikeGraceDays;
        if (unpaidDays >= quitAt+grace) return NpcState.QUIT;
        if (unpaidDays >= strikeAt+grace) return NpcState.ON_STRIKE;
        if (unpaidDays >= warnAt+grace) return NpcState.UNPAID_WARNING;
        return NpcState.ACTIVE;
    }
    public static boolean willWork(NpcState s){ return s==NpcState.ACTIVE || s==NpcState.UNPAID_WARNING; }
}
