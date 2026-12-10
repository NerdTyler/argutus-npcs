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
    // 1.5.52 tier alignment: ONE qualifying definition for daily beat + recalcTier.
    // Kind is not an input — a housed faction WORKER counts like a housed citizen
    // (the old recalcTier CITIZEN-only count read NONE for Argutus: 2 citizens +
    // 12 housed workers; aligned count 14 = TOWN, company-eligible).
    private static PopulationTiers.TierCandidate cand(boolean faction, boolean housed, boolean excluded,
            boolean zombie, boolean child, boolean elder, boolean injured, boolean touring, boolean settled){
        return new PopulationTiers.TierCandidate(faction, housed, excluded, zombie, child, elder, injured, touring, settled);
    }
    @Test void housedFactionAdultSettledCounts(){
        assertEquals(1.0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,false,false,true), 0.5), 0.001);
        // fourteen such records (Argutus live shape) reach TOWN
        int q = (int) Math.floor(14 * PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,false,false,true), 0.5));
        assertEquals(Tier.TOWN, PopulationTiers.tierFor(q, 5, 10, 20));
        assertTrue(PopulationTiers.npcCompanyEligible(PopulationTiers.tierFor(q, 5, 10, 20)));
    }
    @Test void unsettledOrUnhousedOrForeignCountsNothing(){
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,false,false,false), 0.5), 0.001); // unpaid proxy
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,false,false,false,false,false,false,false,true), 0.5), 0.001); // no bed
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(false,true,false,false,false,false,false,false,true), 0.5), 0.001); // company/band owned
    }
    @Test void excludedAndZombieCountNothing(){
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,true,true,false,false,false,false,false,true), 0.5), 0.001); // dead/quit/disabled/prisoner
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,true,false,true,false,false,false,false,true), 0.5), 0.001); // zombie
    }
    @Test void childWeightedElderFull(){
        assertEquals(0.5, PopulationTiers.qualifyingWeight(cand(true,true,false,false,true,false,false,false,false), 0.5), 0.001);
        assertEquals(1.0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,true,false,false,false), 0.5), 0.001);
        // branch order: touring child/elder still count (daily beat judges them first)
        assertEquals(0.5, PopulationTiers.qualifyingWeight(cand(true,true,false,false,true,false,false,true,false), 0.5), 0.001);
        assertEquals(1.0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,true,false,true,false), 0.5), 0.001);
    }
    @Test void injuredNeedsFedStipendedTouringAdultNothing(){
        assertEquals(1.0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,true,false,true), 0.5), 0.001);
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,true,false,false), 0.5), 0.001);
        assertEquals(0, PopulationTiers.qualifyingWeight(cand(true,true,false,false,false,false,false,true,true), 0.5), 0.001); // touring adult, even paid
    }
}
