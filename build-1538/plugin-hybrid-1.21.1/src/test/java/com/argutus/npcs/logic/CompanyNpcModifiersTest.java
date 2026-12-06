package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class CompanyNpcModifiersTest {
    @Test void industryMatchBoostsRate(){ assertEquals(1.10, CompanyNpcModifiers.forIndustryMatch(true).rateMult(), 0.001); assertEquals(Modifiers.neutral(), CompanyNpcModifiers.forIndustryMatch(false)); }
    @Test void tierScalesRateAndCap(){ var t5=CompanyNpcModifiers.forTier(5); assertEquals(1.08, t5.rateMult(), 0.001); assertEquals(4, t5.workerCapBonus()); assertEquals(Modifiers.neutral().rateMult(), CompanyNpcModifiers.forTier(1).rateMult(), 0.001); }
    @Test void tierClamps(){ assertEquals(CompanyNpcModifiers.forTier(5), CompanyNpcModifiers.forTier(99)); }
    @Test void blessedCrewsEatLessAndRarelyStrike(){ var m=CompanyNpcModifiers.forClimateStatus("blessed"); assertEquals(0.90, m.foodMult(), 0.001); assertEquals(0.50, m.strikeSpeedMult(), 0.001); }
    @Test void certifiedBoostStaysSmall(){ assertEquals(1.05, CompanyNpcModifiers.forClimateStatus("certified").rateMult(), 0.001); }
    @Test void collectivizedEqualizes(){ assertTrue(CompanyNpcModifiers.forClimateStatus("collectivized").wageEqualized()); }
    @Test void unknownStatusNeutral(){ assertEquals(Modifiers.neutral(), CompanyNpcModifiers.forClimateStatus("nope")); assertEquals(Modifiers.neutral(), CompanyNpcModifiers.forClimateStatus(null)); }
}
