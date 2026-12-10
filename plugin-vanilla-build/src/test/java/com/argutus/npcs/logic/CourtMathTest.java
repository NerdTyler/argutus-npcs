package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** §91.1 courts pure math (1.5.54). */
class CourtMathTest {
    @Test void flavourByGovernment() {
        assertEquals("independent court", CourtMath.courtKind("republic"));
        assertEquals("regime court", CourtMath.courtKind("fascist"));
        assertEquals("regime court", CourtMath.courtKind("junta"));
        assertEquals("royal justice", CourtMath.courtKind("monarchy"));
        assertEquals("lord's court", CourtMath.courtKind("feudal"));
        assertEquals("temple court", CourtMath.courtKind("theocracy"));
        assertEquals("people's tribunal", CourtMath.courtKind("collective"));
        assertEquals("evidence tribunal", CourtMath.courtKind("technocracy"));
        assertEquals("market court", CourtMath.courtKind("oligarchy"));
        assertEquals("arbitration", CourtMath.courtKind("warband"));
        assertEquals("arbitration", CourtMath.courtKind("anarchist"));
    }
    @Test void credibilityAndSpeed() {
        assertTrue(CourtMath.baseCredibility("republic") > CourtMath.baseCredibility("fascist"));
        assertTrue(CourtMath.baseCredibility("technocracy") >= CourtMath.baseCredibility("republic"));
        assertTrue(CourtMath.hearingDelayDays("fascist") < CourtMath.hearingDelayDays("republic"));
    }
    @Test void evidenceDrivesVerdict() {
        assertTrue(CourtMath.guiltyChance(0.9, "republic", 0, false, 0.5)
                > CourtMath.guiltyChance(0.1, "republic", 0, false, 0.5));
        // Technocracy weights evidence hardest at the top end.
        assertTrue(CourtMath.guiltyChance(1.0, "technocracy", 0, false, 0.5)
                > CourtMath.guiltyChance(1.0, "oligarchy", 0, false, 0.5));
        // Regime bias: weak evidence still convicts more under Fascism.
        assertTrue(CourtMath.guiltyChance(0.1, "fascist", 0, false, 0.5)
                > CourtMath.guiltyChance(0.1, "republic", 0, false, 0.5));
    }
    @Test void precedentBinds() {
        double none = CourtMath.guiltyChance(0.5, "republic", 0, false, 0.5);
        assertTrue(CourtMath.guiltyChance(0.5, "republic", 1, false, 0.5) > none);
        assertTrue(CourtMath.guiltyChance(0.5, "republic", -1, false, 0.5) < none);
    }
    @Test void bribedJudgeCollapsesCase() {
        assertTrue(CourtMath.guiltyChance(1.0, "republic", 1, true, 0.9) < 0.05);
        assertTrue(CourtMath.guiltyChance(1.0, "republic", 0, true, 0.9)
                < CourtMath.guiltyChance(1.0, "republic", 0, true, 0.1));
    }
    @Test void finesByKindAndCap() {
        assertTrue(CourtMath.fine("antitrust", 1.0, 100000) > CourtMath.fine("defamation", 1.0, 100000));
        assertEquals(500, CourtMath.fine("antitrust", 1.0, 500), 0.001);
        assertTrue(CourtMath.fine("fraud", 1.0, 100000) > CourtMath.fine("fraud", 0.0, 100000));
    }
    @Test void appealsWhereTypeAllows() {
        assertTrue(CourtMath.appealAllowed("republic"));
        assertTrue(CourtMath.appealAllowed("technocracy"));
        assertFalse(CourtMath.appealAllowed("fascist"));
        assertFalse(CourtMath.appealAllowed("warband"));
        assertTrue(CourtMath.appealFlipChance("oligarchy", 0.4) > CourtMath.appealFlipChance("republic", 0.8));
        assertEquals(0, CourtMath.appealFlipChance("fascist", 0.3), 0.001);
    }
    @Test void judicialIndependence() {
        assertFalse(CourtMath.canRemoveJudge("republic"));
        assertTrue(CourtMath.canRemoveJudge("fascist"));
        assertTrue(CourtMath.removalLegitimacyCost("republic") > CourtMath.removalLegitimacyCost("fascist"));
    }
    @Test void verdictLegitimacy() {
        assertTrue(CourtMath.verdictLegitimacy("republic", true, 0.8) > 0);
        assertTrue(CourtMath.verdictLegitimacy("fascist", true, 0.3) < 0);
    }
    @Test void evidenceBySource() {
        assertTrue(CourtMath.evidenceFor("bribery", true) > CourtMath.evidenceFor("defamation", false));
        assertTrue(CourtMath.evidenceFor("fraud", false) >= 0.75);
    }
}
