package com.argutus.npcs.logic;
/** Personality traits: small rate/wage/food effects, never player-tier power (SPEC). */
public enum Traits {
    NONE(1.00,1.00,1.00,0), STRONG(1.15,1.10,1.10,0), LAZY(0.80,0.85,1.00,0),
    NIGHT_OWL(1.00,1.00,1.00,0), CLUMSY(0.90,0.95,1.00,0), HEARTY(1.05,1.00,0.75,0),
    BIG_EATER(1.05,1.00,1.50,0), LOYAL(1.00,0.95,1.00,1), RESTLESS(1.05,1.00,1.00,-0),
    SLY(1.00,1.00,1.00,0); // crime-prone (CrimeMath): neutral rates, sticky fingers under hardship
    public final double rateMult, wageMult, foodMult; public final int strikeGraceDays;
    Traits(double r,double w,double f,int g){rateMult=r;wageMult=w;foodMult=f;strikeGraceDays=g;}
    public static Traits byName(String n){ try{ return valueOf(n.toUpperCase()); }catch(Exception e){ return NONE; } }
}
