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
}
