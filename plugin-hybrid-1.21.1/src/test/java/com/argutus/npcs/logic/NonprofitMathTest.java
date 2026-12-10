package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class NonprofitMathTest {
    @Test void missionsKnown(){ assertTrue(NonprofitMath.knownMission("relief-kitchen")); assertFalse(NonprofitMath.knownMission("mining")); }
    @Test void ratioBands(){ assertEquals(0.8,NonprofitMath.missionRatio(80,20),0.001); assertEquals(2,NonprofitMath.ratioBand(0.8,0.7,0.5)); assertEquals(1,NonprofitMath.ratioBand(0.6,0.7,0.5)); assertEquals(0,NonprofitMath.ratioBand(0.3,0.7,0.5)); assertEquals(1.0,NonprofitMath.missionRatio(0,0)); }
    @Test void surplusForcedToMission(){ assertEquals(4000,NonprofitMath.surplusAboveCeiling(9000,5000)); assertTrue(NonprofitMath.dailyMissionSpend(9000,0.05,200,5000)>200); assertEquals(0,NonprofitMath.dailyMissionSpend(0,0.05,200,5000)); }
    @Test void legitimacyFromVerifiedOutputCapped(){ assertTrue(NonprofitMath.legitimacyFromOutput(400,0.05,2)>0); assertEquals(2,NonprofitMath.legitimacyFromOutput(1000000,0.05,2),0.001); }
    @Test void govFlavour(){ assertTrue(NonprofitMath.govModifier("collective","relief-kitchen")>NonprofitMath.govModifier("fascist","relief-kitchen")); assertTrue(NonprofitMath.govModifier("junta","veterans-aid")>NonprofitMath.govModifier("junta","orphanage")); }
    @Test void fraudDiscovery(){ assertTrue(NonprofitMath.fraudDiscoveryChance(0,"technocracy",true)>NonprofitMath.fraudDiscoveryChance(2,"republic",false)); }
}
