package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** §90.1 press pure math (1.5.53). */
class PressMathTest {
    @Test void reachScalesWithKindAndTownSize() {
        assertTrue(PressMath.baseReach("state", 40) > PressMath.baseReach("underground", 40));
        assertTrue(PressMath.baseReach("state", 40) > PressMath.baseReach("state", 2));
        assertEquals(0.7, PressMath.baseReach("state", 100), 0.001);
    }
    @Test void weightIsReachTimesCredibility() {
        assertEquals(0.25, PressMath.weight(0.5, 0.5), 0.001);
        assertEquals(0, PressMath.weight(0, 1), 0.001);
        assertEquals(1, PressMath.weight(2, 2), 0.001); // clamped
    }
    @Test void amplificationBoostsAndCaps() {
        double f = PressMath.amplificationFactor(0.3, 0, 0, 1.0, 2.0, 1.0);
        assertEquals(1.3, f, 0.001);
        assertEquals(2.0, PressMath.amplificationFactor(5, 0, 0, 1.0, 2.0, 1.0), 0.001); // cap
        assertEquals(1.0, PressMath.amplificationFactor(0, 0, 0, 1.0, 2.0, 1.0), 0.001);
    }
    @Test void rivalPaperHitsTwiceOwnPaperBuries() {
        double rival = PressMath.amplificationFactor(0, 0, 0.25, 1.0, 2.0, 1.0);
        double independent = PressMath.amplificationFactor(0.25, 0, 0, 1.0, 2.0, 1.0);
        assertTrue(rival > independent);
        double buried = PressMath.amplificationFactor(0.3, 0.4, 0, 1.0, 2.0, 1.0);
        assertTrue(buried < 1.0);
        assertTrue(PressMath.amplificationFactor(0, 10, 0, 1.0, 2.0, 1.0) >= 0.2); // floor: word leaks
    }
    @Test void credibilityEventsAndDecay() {
        assertTrue(PressMath.credibilityAfter(0.8, "burial-proven", 0) < 0.7);
        assertTrue(PressMath.credibilityAfter(0.3, "censored", 0) > 0.3);
        double decayed = PressMath.credibilityAfter(0.9, null, 0.1);
        assertTrue(decayed < 0.9 && decayed > 0.5);
    }
    @Test void censorshipByGovernment() {
        assertFalse(PressMath.canCensor("republic", "underground")); // Republic cannot censor
        assertFalse(PressMath.canCensor("anarchist", "company"));
        assertTrue(PressMath.canCensor("fascist", "underground"));
        assertFalse(PressMath.canCensor("fascist", "state")); // its own gazette
        assertTrue(PressMath.canCensor("theocracy", "underground"));
        assertFalse(PressMath.canCensor("oligarchy", "company")); // buys editors instead
        assertTrue(PressMath.censorshipLegitimacyCost("fascist", 0.5) > 0);
    }
    @Test void nativeKindsAndUnderground() {
        assertEquals("state", PressMath.nativeOutletKind("junta"));
        assertEquals("workers", PressMath.nativeOutletKind("collective"));
        assertEquals("church", PressMath.nativeOutletKind("theocracy"));
        assertEquals("", PressMath.nativeOutletKind("republic"));
        assertTrue(PressMath.undergroundEligible("fascist", true, 20, 8));
        assertFalse(PressMath.undergroundEligible("fascist", false, 20, 8));
        assertTrue(PressMath.undergroundEligible("anarchist", false, 20, 8));
        assertFalse(PressMath.undergroundEligible("anarchist", false, 3, 8));
    }
    @Test void companyPaperAndBarredRepublic() {
        assertTrue(PressMath.companyPaperEligible(20000, 10000, "republic", false));
        assertFalse(PressMath.companyPaperEligible(20000, 10000, "republic", true)); // §8 applies
        assertTrue(PressMath.companyPaperEligible(20000, 10000, "oligarchy", true));
        assertFalse(PressMath.companyPaperEligible(500, 10000, "oligarchy", false));
    }
    @Test void buyPriceAndAdvertising() {
        assertTrue(PressMath.buyPrice(0.5, 0.5, 1000) > PressMath.buyPrice(0.1, 0.1, 0));
        double ad = PressMath.advertisingEffect(10000, 0.7, 0.8, 0.5);
        assertEquals(0.5, ad, 0.001); // capped
        assertTrue(PressMath.advertisingEffect(100, 0.7, 0.8, 0.5)
                > PressMath.advertisingEffect(100, 0.1, 0.1, 0.5));
        assertEquals(0, PressMath.advertisingEffect(0, 0.7, 0.8, 0.5), 0.001);
    }
    @Test void upkeepByKind() {
        assertTrue(PressMath.dailyUpkeep("state", 0.7) > PressMath.dailyUpkeep("underground", 0.25));
    }
}
