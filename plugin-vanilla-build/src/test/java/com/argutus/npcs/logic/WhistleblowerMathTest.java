package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** §92.3 whistleblower pure math (1.5.55). */
class WhistleblowerMathTest {
    @Test void evidenceQuality() {
        assertTrue(WhistleblowerMath.evidenceFor("corruption", true, 0)
                > WhistleblowerMath.evidenceFor("abuse", false, 0));
        assertTrue(WhistleblowerMath.evidenceFor("fraud", false, 1.0)
                > WhistleblowerMath.evidenceFor("fraud", false, 0));
    }
    @Test void protectionTable() {
        assertEquals("protection law", WhistleblowerMath.protection("republic"));
        assertEquals("traitor", WhistleblowerMath.protection("fascist"));
        assertEquals("confessor seal", WhistleblowerMath.protection("theocracy"));
        assertEquals("price on their head", WhistleblowerMath.protection("oligarchy"));
        assertTrue(WhistleblowerMath.reportLegitimacy("republic", 0.9) > 0);
        assertTrue(WhistleblowerMath.reportLegitimacy("fascist", 0.9) < 0);
    }
    @Test void scandalScalesWithEvidence() {
        assertTrue(WhistleblowerMath.publishScandalCost("republic", 0.9, 2000)
                > WhistleblowerMath.publishScandalCost("republic", 0.2, 200));
        assertTrue(WhistleblowerMath.publishScandalCost("republic", 0.9, 2000)
                > WhistleblowerMath.publishScandalCost("oligarchy", 0.9, 2000));
    }
    @Test void silenceAndSilencing() {
        assertTrue(WhistleblowerMath.silencePrice(0.9, 50000, 100000)
                > WhistleblowerMath.silencePrice(0.2, 1000, 100000));
        assertTrue(WhistleblowerMath.silencingChance("fascist", 0.5)
                > WhistleblowerMath.silencingChance("republic", 0.5));
        assertEquals("worse", WhistleblowerMath.silencingForm("fascist", 0.9));
        assertEquals("bribe", WhistleblowerMath.silencingForm("oligarchy", 0.1));
    }
    @Test void falseWhistleblowers() {
        assertTrue(WhistleblowerMath.falseCollapseChance(0.1) > WhistleblowerMath.falseCollapseChance(0.9));
        assertTrue(WhistleblowerMath.defamationExposure("republic")
                > WhistleblowerMath.defamationExposure("oligarchy"));
    }
}
