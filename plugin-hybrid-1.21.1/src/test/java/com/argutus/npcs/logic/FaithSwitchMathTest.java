package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FaithSwitchMathTest {

    @Test void authorityMatrix() {
        assertEquals(FaithSwitchMath.Authority.DECREE, FaithSwitchMath.authorityFor("fascist"));
        assertEquals(FaithSwitchMath.Authority.DECREE, FaithSwitchMath.authorityFor("monarchy"));
        assertEquals(FaithSwitchMath.Authority.DECREE_WITH_COUNCIL, FaithSwitchMath.authorityFor("junta"));
        assertEquals(FaithSwitchMath.Authority.MEMBER_VOTE, FaithSwitchMath.authorityFor("republic"));
        assertEquals(FaithSwitchMath.Authority.MEMBER_VOTE, FaithSwitchMath.authorityFor("collective"));
        assertEquals(FaithSwitchMath.Authority.CONCLAVE, FaithSwitchMath.authorityFor("theocracy"));
        assertEquals(FaithSwitchMath.Authority.FIEF_ASSENT, FaithSwitchMath.authorityFor("feudal"));
        assertEquals(FaithSwitchMath.Authority.TRIBUNAL, FaithSwitchMath.authorityFor("technocracy"));
        assertEquals(FaithSwitchMath.Authority.CHARTER_AMENDMENT, FaithSwitchMath.authorityFor("oligarchy"));
        assertEquals(FaithSwitchMath.Authority.CONSENSUS, FaithSwitchMath.authorityFor("anarchist"));
        assertEquals(FaithSwitchMath.Authority.GLORY_DEED, FaithSwitchMath.authorityFor("warband"));
    }

    @Test void theocracyPrivilege() {
        assertTrue(FaithSwitchMath.theocracyFoundingPrivilege(true, false));   // born a theocracy
        assertTrue(FaithSwitchMath.theocracyFoundingPrivilege(false, true));   // converted later, no state faith
        assertFalse(FaithSwitchMath.theocracyFoundingPrivilege(false, false)); // everyone else pays the normal route
    }

    @Test void presenceGating() {
        assertTrue(FaithSwitchMath.presenceSatisfied(12, false, false, false));  // foothold by adherents
        assertTrue(FaithSwitchMath.presenceSatisfied(2, true, false, false));    // foothold by temple
        assertFalse(FaithSwitchMath.presenceSatisfied(2, false, false, false));  // no foothold, no switch
        assertTrue(FaithSwitchMath.presenceSatisfied(0, false, true, false));    // secularization waived
        assertTrue(FaithSwitchMath.presenceSatisfied(0, false, false, true));    // founding privilege waived
    }

    @Test void timingRules() {
        assertTrue(FaithSwitchMath.timingAllowed(31, 30, false, false));
        assertFalse(FaithSwitchMath.timingAllowed(10, 30, false, false));  // cooldown
        assertFalse(FaithSwitchMath.timingAllowed(90, 30, true, false));   // wartime ban
        assertTrue(FaithSwitchMath.timingAllowed(90, 30, true, true));     // government-change-forced exception
    }

    @Test void costsAndRemnant() {
        assertEquals(300, FaithSwitchMath.rededicationCost(100, 3), 0.001);
        assertEquals(0, FaithSwitchMath.rededicationCost(100, 0), 0.001);
        assertTrue(FaithSwitchMath.loyalistRemnantForms(55));
        assertFalse(FaithSwitchMath.loyalistRemnantForms(30));
    }

    @Test void npcSwitchConditions() {
        // (a) collapse + sustained challenger
        assertTrue(FaithSwitchMath.npcSwitchAllowed(20, 35, 7, 7, 25, false, false));
        assertFalse(FaithSwitchMath.npcSwitchAllowed(20, 35, 3, 7, 25, false, false)); // not sustained
        assertFalse(FaithSwitchMath.npcSwitchAllowed(40, 45, 9, 7, 25, false, false)); // state faith not collapsed
        // (b) reformer persona
        assertTrue(FaithSwitchMath.npcSwitchAllowed(60, 10, 0, 7, 25, true, false));
        // (c) civil-war settlement
        assertTrue(FaithSwitchMath.npcSwitchAllowed(60, 10, 0, 7, 25, false, true));
    }
}
