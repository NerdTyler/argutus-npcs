package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
/** §92.1 shareholder pure math (1.5.55). */
class ShareholderMathTest {
    @Test void controlNeedsStrictMajority() {
        assertFalse(ShareholderMath.isControl(500, 1000));
        assertTrue(ShareholderMath.isControl(501, 1000));
        assertEquals(101, ShareholderMath.sharesToControl(400, 1000));
        assertEquals(0, ShareholderMath.sharesToControl(600, 1000));
    }
    @Test void quorumAndThresholds() {
        // Under quorum, closed = failed; open = still open.
        assertEquals("OPEN", ShareholderMath.verdict("dividend", 100, 0, 1000, 0.25, false));
        assertEquals("FAILED", ShareholderMath.verdict("dividend", 100, 0, 1000, 0.25, true));
        // Dividend: quarter of outstanding yes + majority of cast passes.
        assertEquals("PASSED", ShareholderMath.verdict("dividend", 300, 100, 1000, 0.25, true));
        // Merger is a supermajority act: 300/1000 yes fails even winning the cast.
        assertEquals("FAILED", ShareholderMath.verdict("merger", 300, 100, 1000, 0.25, true));
        assertEquals("PASSED", ShareholderMath.verdict("merger", 600, 100, 1000, 0.25, true));
        assertEquals("FAILED", ShareholderMath.verdict("ceo-removal", 200, 300, 1000, 0.25, true));
    }
    @Test void proposalThresholds() {
        assertTrue(ShareholderMath.proposalThreshold("merger") > ShareholderMath.proposalThreshold("dividend"));
    }
    @Test void raidPaceByGovernment() {
        assertTrue(ShareholderMath.raidPaceShare("oligarchy") > ShareholderMath.raidPaceShare("republic"));
        assertTrue(ShareholderMath.raidPaceShare("republic") > ShareholderMath.raidPaceShare("collective"));
        assertEquals(450, ShareholderMath.raidBudget(10000, 1000, 0.05, 500), 0.001);
        assertEquals(0, ShareholderMath.raidBudget(500, 1000, 0.05, 500), 0.001);
    }
    @Test void disclosureAndPillLaw() {
        assertEquals(25, ShareholderMath.disclosureBand(0.30));
        assertEquals(0, ShareholderMath.disclosureBand(0.01));
        assertTrue(ShareholderMath.disclosureRequired("republic"));
        assertFalse(ShareholderMath.disclosureRequired("oligarchy"));
        assertTrue(ShareholderMath.poisonPillLawful("republic"));
        assertTrue(ShareholderMath.poisonPillLawful("oligarchy"));
        assertFalse(ShareholderMath.poisonPillLawful("collective"));
        assertFalse(ShareholderMath.poisonPillLawful("fascist"));
        assertFalse(ShareholderMath.poisonPillLawful("anarchist"));
    }
    @Test void dividendPressure() {
        Map<String,Integer> h = Map.of("CITIZEN:a", 300, "PLAYER:ceo", 700);
        double up = ShareholderMath.dividendPressureMove(0.2, h, Map.of("CITIZEN:a","MISER"), 1000, 0.05, 0.05);
        assertTrue(up > 0);
        double down = ShareholderMath.dividendPressureMove(0.8, h, Map.of("CITIZEN:a","ZEALOT"), 1000, 0.05, 0.05);
        assertTrue(down < 0);
        // Small holders do not press.
        assertEquals(0, ShareholderMath.dividendPressureMove(0.2, Map.of("CITIZEN:a",10),
                Map.of("CITIZEN:a","MISER"), 1000, 0.05, 0.05), 0.001);
    }
}
