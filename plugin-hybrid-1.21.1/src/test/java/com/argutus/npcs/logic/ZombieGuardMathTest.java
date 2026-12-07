package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class ZombieGuardMathTest {
    @Test void linkedVillagerInfectionBlocked(){ assertTrue(ZombieGuardMath.blocksTransform(true, "ZOMBIE_VILLAGER")); }
    @Test void unlinkedVillagerTransformsFreely(){ assertFalse(ZombieGuardMath.blocksTransform(false, "ZOMBIE_VILLAGER")); }
    @Test void cureTransformNeverBlocked(){ assertFalse(ZombieGuardMath.blocksTransform(true, "VILLAGER")); }
    @Test void otherTransformsNeverBlocked(){ assertFalse(ZombieGuardMath.blocksTransform(true, "DROWNED")); assertFalse(ZombieGuardMath.blocksTransform(true, "ZOMBIE")); }
    @Test void cureProceedsWhenBodyFound(){ assertNull(ZombieGuardMath.cureCheck("ACTIVE", true)); }
    @Test void cureProceedsEvenWhenBooksSayDead(){ assertNull(ZombieGuardMath.cureCheck("DEAD", true)); }
    @Test void deadWithoutBodyIsGone(){ assertEquals("gone", ZombieGuardMath.cureCheck("DEAD", false)); }
    @Test void quitWithoutBodyIsGone(){ assertEquals("gone", ZombieGuardMath.cureCheck("QUIT", false)); }
    @Test void livingWithoutBodyIsNotFound(){ assertEquals("not-found", ZombieGuardMath.cureCheck("ACTIVE", false)); assertEquals("not-found", ZombieGuardMath.cureCheck("UNPAID_WARNING", false)); }
    @Test void turnedBodySunCombustionBlocked(){ assertTrue(ZombieGuardMath.blocksSunCombustion(true, true, true)); }
    @Test void unlinkedZombieBurnsAsVanilla(){ assertFalse(ZombieGuardMath.blocksSunCombustion(false, true, true)); }
    @Test void subclassCombustionNeverBlocked(){ assertFalse(ZombieGuardMath.blocksSunCombustion(true, true, false)); }
    @Test void unturnedBodyNeverSunBlocked(){ assertFalse(ZombieGuardMath.blocksSunCombustion(true, false, true)); }

    // §83 (1.5.46): mutual non-aggression — a record-linked zombie never
    // targets a fellow record, and no record-linked NPC targets a
    // record-linked zombie. Wild mobs and unlinked bodies are untouched.
    @Test void zombieNeverTargetsFellowNpc(){ assertTrue(ZombieGuardMath.blocksTargeting(true, true, true, false)); }
    @Test void npcNeverTargetsRecordZombie(){ assertTrue(ZombieGuardMath.blocksTargeting(true, false, true, true)); }
    @Test void zombieVsZombieBothRecordsBlocked(){ assertTrue(ZombieGuardMath.blocksTargeting(true, true, true, true)); }
    @Test void wildZombieTargetsNpcFreely(){ assertFalse(ZombieGuardMath.blocksTargeting(false, true, true, false)); }
    @Test void npcTargetsWildZombieFreely(){ assertFalse(ZombieGuardMath.blocksTargeting(true, false, false, true)); }
    @Test void linkedVillagersTargetEachOtherFreely(){ assertFalse(ZombieGuardMath.blocksTargeting(true, false, true, false)); }
    @Test void unlinkedPairUntouched(){ assertFalse(ZombieGuardMath.blocksTargeting(false, false, false, false)); }

    // §83: the flesh counter — a fed day resets it, a fleshless day
    // advances it, and the starvation verdict lands at the threshold.
    @Test void fedDayResetsFleshlessCount(){ assertEquals(0, ZombieGuardMath.fleshlessDaysAfter(true, 2)); }
    @Test void fleshlessDayAdvancesCount(){ assertEquals(1, ZombieGuardMath.fleshlessDaysAfter(false, 0)); assertEquals(3, ZombieGuardMath.fleshlessDaysAfter(false, 2)); }
    @Test void starvedAtThreeFleshlessDays(){ assertFalse(ZombieGuardMath.starved(2, 3)); assertTrue(ZombieGuardMath.starved(3, 3)); assertTrue(ZombieGuardMath.starved(4, 3)); }
    @Test void starveThresholdNeverBelowOne(){ assertTrue(ZombieGuardMath.starved(1, 0)); }
}
