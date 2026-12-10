package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** §90.3 political parties pure math (1.5.53). */
class PartyMathTest {
    @Test void formationThreshold() {
        assertTrue(PartyMath.formationEligible(25, 25, false, 20, 8));
        assertFalse(PartyMath.formationEligible(24, 25, false, 20, 8));
        assertFalse(PartyMath.formationEligible(40, 25, true, 20, 8)); // one per platform
        assertFalse(PartyMath.formationEligible(40, 25, false, 3, 8));
    }
    @Test void initialStateByGovernment() {
        assertEquals("BANNED", PartyMath.initialState("fascist", "republic"));
        assertEquals("BANNED", PartyMath.initialState("theocracy", "anarchist"));
        assertEquals("ABSORBED", PartyMath.initialState("collective", "oligarchy"));
        assertEquals("ACTIVE", PartyMath.initialState("republic", "oligarchy"));
        assertEquals("ACTIVE", PartyMath.initialState("fascist", "fascist")); // regime party
        assertTrue(PartyMath.banEligible("junta"));
        assertFalse(PartyMath.banEligible("republic"));
        assertTrue(PartyMath.absorbEligible("collective"));
    }
    @Test void membershipPowerBuyPrice() {
        assertEquals(10, PartyMath.membershipFromShare(40, 25));
        assertTrue(PartyMath.power(1000, 10, 25) > PartyMath.power(0, 0, 0));
        assertTrue(PartyMath.buyPrice(1000, 10, 25) > PartyMath.buyPrice(0, 0, 0));
    }
    @Test void campaignSpendVsSpend() {
        double unopposed = PartyMath.campaignPoints(400, 0, 0.08, 1.5);
        double opposed = PartyMath.campaignPoints(400, 400, 0.08, 1.5);
        assertTrue(unopposed > opposed && opposed > 0);
        assertEquals(1.5, PartyMath.campaignPoints(100000, 0, 0.08, 1.5), 0.001); // cap
        assertEquals(0, PartyMath.campaignPoints(0, 0, 0.08, 1.5), 0.001);
        assertEquals(0, PartyMath.campaignSpend(500, 1000, 0.05, 500), 0.001); // reserve
        assertTrue(PartyMath.campaignSpend(10000, 1000, 0.05, 500) > 0);
    }
    @Test void donationHonourVsScandal() {
        assertTrue(PartyMath.donationHonour(1000, "republic", "ACTIVE") > 0);
        assertTrue(PartyMath.donationHonour(1000, "fascist", "BANNED") < 0);
        assertTrue(PartyMath.donationHonour(1000, "republic", "ACTIVE")
                > PartyMath.donationHonour(1000, "collective", "ACTIVE"));
    }
    @Test void splitMath() {
        assertTrue(PartyMath.splitDue(3, 3, 0.1, 0.5));
        assertFalse(PartyMath.splitDue(2, 3, 0.1, 0.5));
        double share = PartyMath.splitShare(3, 0.9);
        assertTrue(share >= 0.2 && share <= 0.6);
    }
    @Test void lobbyToPartyPocketsSlice() {
        double[] honest = PartyMath.lobbyToParty(1000, 0.0, 0.4);
        assertEquals(1000, honest[0], 0.001); assertEquals(0, honest[1], 0.001);
        double[] corrupt = PartyMath.lobbyToParty(1000, 0.9, 0.4);
        assertEquals(400, corrupt[1], 0.001); // cap share
        assertEquals(600, corrupt[0], 0.001);
        assertTrue(PartyMath.lobbyToPartyMultiplier() > 1.0); // cheaper than raw sympathy
    }
    @Test void candidateScore() {
        assertTrue(PartyMath.candidateScore(20, 5000, 5) > PartyMath.candidateScore(2, 0, 1));
    }
}
