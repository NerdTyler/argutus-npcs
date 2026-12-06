package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*; import java.util.List;
class ModifierStackTest {
    @Test void noLayersIsTraitOnly(){ var r=ModifierStack.resolve(0.28, 25, Traits.STRONG, "miner", List.of()); assertEquals(0.28*1.15, r.rateFraction(), 0.001); assertEquals(27.50, r.dailyWage(), 0.001); }
    @Test void hardRateCeilingHoldsUnderFullStack(){
        var layers=List.of(GovNpcModifiers.forGovernment("fascist"), GovNpcModifiers.forDoctrine("industrial"), CompanyNpcModifiers.forIndustryMatch(true), CompanyNpcModifiers.forTier(5), CompanyNpcModifiers.forClimateStatus("certified"));
        var r=ModifierStack.resolve(0.28, 25, Traits.STRONG, "miner", layers);
        assertTrue(r.rateFraction() <= 0.50, "stacked rate must never exceed half a player");
    }
    @Test void roleBoostAppliesOnlyToMatchingRole(){
        var layers=List.of(GovNpcModifiers.forDoctrine("agrarian"));
        assertEquals(0.28*1.10, ModifierStack.resolve(0.28, 25, Traits.NONE, "farmer", layers).rateFraction(), 0.001);
        assertEquals(0.28, ModifierStack.resolve(0.28, 25, Traits.NONE, "miner", layers).rateFraction(), 0.001);
    }
    @Test void collectiveEqualizationWipesTraitWage(){
        var layers=List.of(GovNpcModifiers.forGovernment("collective"));
        var strong=ModifierStack.resolve(0.28, 25, Traits.STRONG, "farmer", layers);
        var lazy=ModifierStack.resolve(0.28, 25, Traits.LAZY, "farmer", layers);
        assertEquals(strong.dailyWage(), lazy.dailyWage(), 0.001); assertEquals(25.0, strong.dailyWage(), 0.001);
    }
    @Test void strikeSpeedClamps(){
        var layers=List.of(GovNpcModifiers.forGovernment("warband"), GovNpcModifiers.forGovernment("republic"));
        assertTrue(ModifierStack.resolve(0.28, 25, Traits.NONE, "guard", layers).strikeSpeedMult() <= 2.0);
        var slow=List.of(GovNpcModifiers.forGovernment("theocracy"), CompanyNpcModifiers.forClimateStatus("blessed"), GovNpcModifiers.forGovernment("fascist"));
        assertTrue(ModifierStack.resolve(0.28, 25, Traits.NONE, "guard", slow).strikeSpeedMult() >= 0.25);
    }
    @Test void capBonusesSum(){ var layers=List.of(GovNpcModifiers.forGovernment("oligarchy"), CompanyNpcModifiers.forTier(3)); assertEquals(4, ModifierStack.resolve(0.28, 25, Traits.NONE, "miner", layers).workerCapBonus()); }
    @Test void fascistSubsidyLowersWage(){ var r=ModifierStack.resolve(0.28, 25, Traits.NONE, "miner", List.of(GovNpcModifiers.forGovernment("fascist"))); assertEquals(22.50, r.dailyWage(), 0.001); }
}
