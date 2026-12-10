package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class BribeMathTest {
    @Test void catalogueKnown(){ assertTrue(BribeMath.knownFavour("charter")); assertFalse(BribeMath.knownFavour("government-type")); assertEquals(0,BribeMath.basePrice("government-type")); }
    @Test void miserCheapPrincipledDear(){ double miser=BribeMath.askingPrice("charter",1000,BribeMath.susceptibility("MISER"),50); double princ=BribeMath.askingPrice("charter",1000,BribeMath.susceptibility("PRINCIPLED"),50); assertTrue(miser<princ); }
    @Test void legitimacyRaisesPrice(){ assertTrue(BribeMath.askingPrice("charter",1000,0.5,95)>BribeMath.askingPrice("charter",1000,0.5,5)); }
    @Test void underpayRisksReport(){ assertTrue(BribeMath.reportChance(100,1000,0.1)>BribeMath.reportChance(1000,1000,0.9)); assertTrue(BribeMath.acceptChance(1000,1000,0.9)>BribeMath.acceptChance(100,1000,0.9)); }
    @Test void discoveryRisesWithSizeEspionageAudit(){ double base=BribeMath.discoveryChance(500,0,false,"republic",50); assertTrue(BribeMath.discoveryChance(5000,2,true,"technocracy",90)>base); assertTrue(BribeMath.discoveryChance(500,0,false,"oligarchy",50)<base); }
    @Test void scandalCostByGovernment(){ double rep=BribeMath.scandalLegitimacyCost(1000,2,"republic",false); double barred=BribeMath.scandalLegitimacyCost(1000,2,"republic",true); double olig=BribeMath.scandalLegitimacyCost(1000,2,"oligarchy",false); assertTrue(barred>rep&&rep>olig); }
    @Test void hintsRumourTier(){ assertEquals("known to take gifts",BribeMath.susceptibilityHint(0.9)); assertEquals("incorruptible, probably",BribeMath.susceptibilityHint(0.05)); }
}
