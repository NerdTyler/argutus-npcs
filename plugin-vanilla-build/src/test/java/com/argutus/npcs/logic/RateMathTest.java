package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class RateMathTest {
    @Test void fractionOfPlayer(){ assertEquals(28.0, RateMath.effectiveRate(100, 0.28, Traits.NONE, 1, 10, 0.25), 0.001); }
    @Test void strongFaster(){ assertTrue(RateMath.effectiveRate(100,0.28,Traits.STRONG,1,10,0.25) > 28.0); }
    @Test void lazySlower(){ assertTrue(RateMath.effectiveRate(100,0.28,Traits.LAZY,1,10,0.25) < 28.0); }
    @Test void levelBonusCapsAtPerkCap(){ assertEquals(RateMath.effectiveRate(100,0.28,Traits.NONE,10,10,0.25), RateMath.effectiveRate(100,0.28,Traits.NONE,50,10,0.25), 0.001); }
    @Test void absoluteCeilingHalfPlayer(){ assertTrue(RateMath.effectiveRate(100, 0.9, Traits.STRONG, 10, 10, 0.25) <= 50.0); }
    @Test void expectedOutputScalesWithHours(){ assertEquals(56.0, RateMath.expectedOutput(100,0.28,Traits.NONE,1,10,0.25,2), 0.001); }
}
