package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.1 generations tests: life stages, birth gating, inheritance, expectancy, pensions, tier weights. */
class GenerationMathTest {

    @Test void lifeStages() {
        assertEquals(GenerationMath.LifeStage.CHILD, GenerationMath.stageFor(0, 16, 60));
        assertEquals(GenerationMath.LifeStage.CHILD, GenerationMath.stageFor(15, 16, 60));
        assertEquals(GenerationMath.LifeStage.ADULT, GenerationMath.stageFor(16, 16, 60));
        assertEquals(GenerationMath.LifeStage.ADULT, GenerationMath.stageFor(59, 16, 60));
        assertEquals(GenerationMath.LifeStage.ELDER, GenerationMath.stageFor(60, 16, 60));
        assertEquals(GenerationMath.LifeStage.ELDER, GenerationMath.stageFor(90, 16, 60));
    }

    @Test void birthNeedsTheFullHousehold() {
        assertTrue(GenerationMath.birthChance(true, true, true, true, 0.3, 0.29));
        assertFalse(GenerationMath.birthChance(true, true, true, true, 0.3, 0.31));
        // any missing support condition blocks the birth outright, whatever the roll
        assertFalse(GenerationMath.birthChance(false, true, true, true, 1.0, 0.0));
        assertFalse(GenerationMath.birthChance(true, false, true, true, 1.0, 0.0));
        assertFalse(GenerationMath.birthChance(true, true, false, true, 1.0, 0.0)); // unpaid / on strike
        assertFalse(GenerationMath.birthChance(true, true, true, false, 1.0, 0.0)); // no adult pair
    }

    @Test void traitInheritance() {
        assertEquals(Traits.STRONG, GenerationMath.inheritTrait(Traits.STRONG, Traits.LAZY, 0.10));
        assertEquals(Traits.LAZY, GenerationMath.inheritTrait(Traits.STRONG, Traits.LAZY, 0.60));
        assertEquals(Traits.NONE, GenerationMath.inheritTrait(Traits.STRONG, Traits.LAZY, 0.95));
        assertEquals(Traits.NONE, GenerationMath.inheritTrait(null, null, 0.10));
        assertEquals(Traits.LAZY, GenerationMath.inheritTrait(null, Traits.LAZY, 0.10)); // falls to the other parent
    }

    @Test void faithInheritance() {
        assertEquals("SOLAR", GenerationMath.inheritFaith("SOLAR", "LUNAR", 0.50)); // household majority: A
        assertEquals("LUNAR", GenerationMath.inheritFaith("SOLAR", "LUNAR", 0.20)); // under 0.35: B
        assertEquals("NONE", GenerationMath.inheritFaith("SOLAR", "LUNAR", 0.02));  // small drift tail
        assertEquals("SOLAR", GenerationMath.inheritFaith("SOLAR", null, 0.20));     // no B faith to take
    }

    @Test void lifeExpectancyScalesWithHealth() {
        assertEquals(100, GenerationMath.lifeExpectancyDays(100, 50));
        assertEquals(150, GenerationMath.lifeExpectancyDays(100, 100));
        assertEquals(50, GenerationMath.lifeExpectancyDays(100, 0));
        assertEquals(150, GenerationMath.lifeExpectancyDays(100, 250)); // health clamps at 100
    }

    @Test void pensions() {
        assertEquals(30.0, GenerationMath.pensionAmount(100, 0.3), 0.001);
        assertEquals(0.0, GenerationMath.pensionAmount(100, 0.0), 0.001);
        assertEquals(100.0, GenerationMath.pensionAmount(100, 2.0), 0.001); // fraction clamps at 1
    }

    @Test void tierWeightsAndLabor() {
        assertEquals(0.5, GenerationMath.populationTierWeight(GenerationMath.LifeStage.CHILD, 0.5), 0.001);
        assertEquals(1.0, GenerationMath.populationTierWeight(GenerationMath.LifeStage.ADULT, 0.5), 0.001);
        assertEquals(1.0, GenerationMath.populationTierWeight(GenerationMath.LifeStage.ELDER, 0.5), 0.001); // elders count for tiers
        assertFalse(GenerationMath.countsForLabor(GenerationMath.LifeStage.CHILD));
        assertTrue(GenerationMath.countsForLabor(GenerationMath.LifeStage.ADULT));
        assertFalse(GenerationMath.countsForLabor(GenerationMath.LifeStage.ELDER)); // ...but not for labor
    }
}
