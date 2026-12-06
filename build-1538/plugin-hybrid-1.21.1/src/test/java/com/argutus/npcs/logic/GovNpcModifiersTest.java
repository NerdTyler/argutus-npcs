package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class GovNpcModifiersTest {
    @Test void anarchistBansFactionOwned(){ assertFalse(GovNpcModifiers.forGovernment("anarchist").factionOwnedAllowed()); }
    @Test void oligarchyCompanyCapBonus(){ assertEquals(2, GovNpcModifiers.forGovernment("oligarchy").workerCapBonus()); }
    @Test void collectiveEqualizesWages(){ assertTrue(GovNpcModifiers.forGovernment("collective").wageEqualized()); }
    @Test void warbandThrallsCheapAndStrikeFast(){ var m=GovNpcModifiers.forGovernment("warband"); assertEquals(0.5, m.hireFeeMult(), 0.001); assertEquals(2.0, m.strikeSpeedMult(), 0.001); }
    @Test void fascistSubsidyAndSuppressedStrikes(){ var m=GovNpcModifiers.forGovernment("fascist"); assertEquals(0.90, m.wageMult(), 0.001); assertEquals(0.50, m.strikeSpeedMult(), 0.001); }
    @Test void unknownGovernmentIsNeutral(){ assertEquals(Modifiers.neutral(), GovNpcModifiers.forGovernment("nope")); assertEquals(Modifiers.neutral(), GovNpcModifiers.forGovernment(null)); }
    @Test void agrarianBoostsOnlyFarmers(){ var d=GovNpcModifiers.forDoctrine("agrarian"); assertEquals(1.10, d.rateMultFor("farmer"), 0.001); assertEquals(1.00, d.rateMultFor("miner"), 0.001); }
    @Test void industrialBoostsQuarryAndHauler(){ var d=GovNpcModifiers.forDoctrine("industrial"); assertEquals(1.10, d.rateMultFor("digger"), 0.001); assertEquals(1.10, d.rateMultFor("hauler"), 0.001); assertEquals(1.00, d.rateMultFor("farmer"), 0.001); }
    @Test void scholarlyOnlySpeedsLeveling(){ var d=GovNpcModifiers.forDoctrine("scholarly"); assertEquals(1.25, d.xpMult(), 0.001); assertEquals(1.00, d.rateMult(), 0.001); }
    @Test void technocracyRateCapsAtFivePercent(){ assertEquals(1.0, GovNpcModifiers.technocracyRateMult(0), 0.001); assertEquals(1.05, GovNpcModifiers.technocracyRateMult(1000), 0.001); assertTrue(GovNpcModifiers.technocracyRateMult(25) > 1.0 && GovNpcModifiers.technocracyRateMult(25) < 1.05); }
}
