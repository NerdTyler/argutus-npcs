package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.npcs.logic.PopulationTiers.Tier;
class PopulationTiersTest {
    @Test void thresholds(){ assertEquals(Tier.NONE, PopulationTiers.tierFor(4,5,10,20)); assertEquals(Tier.HAMLET, PopulationTiers.tierFor(5,5,10,20)); assertEquals(Tier.TOWN, PopulationTiers.tierFor(10,5,10,20)); assertEquals(Tier.CITY, PopulationTiers.tierFor(20,5,10,20)); assertEquals(Tier.CITY, PopulationTiers.tierFor(35,5,10,20)); }
    @Test void benefitsScale(){ assertEquals(0, PopulationTiers.claimBonus(Tier.NONE)); assertEquals(2, PopulationTiers.claimBonus(Tier.HAMLET)); assertEquals(5, PopulationTiers.claimBonus(Tier.TOWN)); assertEquals(10, PopulationTiers.claimBonus(Tier.CITY)); assertEquals(5, PopulationTiers.xpBonusPercent(Tier.TOWN)); assertEquals(10, PopulationTiers.xpBonusPercent(Tier.CITY)); }
    @Test void npcCompanyNeedsTown(){ assertFalse(PopulationTiers.npcCompanyEligible(Tier.HAMLET)); assertTrue(PopulationTiers.npcCompanyEligible(Tier.TOWN)); assertTrue(PopulationTiers.npcCompanyEligible(Tier.CITY)); }
    @Test void workedExampleTownIsSlightlyPositive(){
        // SPEC §16.4: 10 citizens, 6 employed. Income/citizen/day = stipend 10 + avg wage share 15 = 25;
        // spend 80% = 20/citizen; faction captures 40% of spend; tax averages 0.5/citizen/day.
        double net = PopulationTiers.estimateDailyNet(10, 6, 10, 1, 5, 20, 0.40, 0.5);
        assertEquals(5.0, net, 0.001);
    }
    @Test void idleTownIsADrain(){
        // Same town, nobody employed: spend is stipend-only (8/citizen), no labor fees, negligible tax.
        double net = PopulationTiers.estimateDailyNet(10, 0, 10, 1, 5, 8, 0.40, 0.0);
        assertTrue(net < 0); assertEquals(-78.0, net, 0.001);
    }
    @Test void desksAndContractsScale(){ assertEquals(1, PopulationTiers.serviceDeskSlots(Tier.HAMLET)); assertEquals(3, PopulationTiers.serviceDeskSlots(Tier.TOWN)); assertEquals(3, PopulationTiers.flavorContractsPerDay(Tier.TOWN)); assertEquals(5, PopulationTiers.flavorContractsPerDay(Tier.CITY)); }
}
