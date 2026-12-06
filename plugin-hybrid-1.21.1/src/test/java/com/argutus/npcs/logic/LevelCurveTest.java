package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class LevelCurveTest {
    @Test void levelOneFree(){ assertEquals(0, LevelCurve.xpForLevel(1)); }
    @Test void curveSteepens(){ assertTrue(LevelCurve.xpForLevel(5)-LevelCurve.xpForLevel(4) > LevelCurve.xpForLevel(2)-LevelCurve.xpForLevel(1)); }
    @Test void roundTrip(){ for(int l=1;l<=20;l++) assertEquals(l, LevelCurve.levelFromXp(LevelCurve.xpForLevel(l))); }
    @Test void prestigeAfterCap(){ assertTrue(LevelCurve.isPrestige(11,10)); assertFalse(LevelCurve.isPrestige(10,10)); }
    @Test void effectiveLevelCaps(){ assertEquals(10, LevelCurve.effectiveLevel(42,10)); }
}
