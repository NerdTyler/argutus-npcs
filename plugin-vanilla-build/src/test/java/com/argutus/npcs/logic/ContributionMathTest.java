package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ContributionMathTest {

    @Test void scoringWeights() {
        var w = ContributionMath.Weights.defaults();
        var s = new ContributionMath.Sources(10, 1000, 2, 100, 1, 1);
        // 10*2 + 1000*0.01 + 2*25 + 100*0.1 + 15 + 20 = 20+10+50+10+15+20 = 125
        assertEquals(125, ContributionMath.score(s, w), 0.001);
        assertEquals(0, ContributionMath.score(new ContributionMath.Sources(0, 0, 0, 0, 0, 0), w), 0.001);
    }

    @Test void promotionNeedsPointsAndTenure() {
        assertTrue(ContributionMath.promotionEligible(500, 30, 500, 30));
        assertFalse(ContributionMath.promotionEligible(5000, 3, 500, 30)); // rich but brand new: no fast graduation
        assertFalse(ContributionMath.promotionEligible(100, 90, 500, 30)); // old but idle hands
    }

    @Test void rankLadder() {
        assertEquals("MEMBER", ContributionMath.nextRank("RECRUIT"));
        assertEquals("OFFICER", ContributionMath.nextRank("MEMBER"));
        assertEquals("LEADER", ContributionMath.nextRank("OFFICER"));
        assertEquals("LEADER", ContributionMath.nextRank("LEADER"));
    }

    @Test void demotionOnlyForCause() {
        assertTrue(ContributionMath.demotionWarranted(true, 0, 30));
        assertTrue(ContributionMath.demotionWarranted(false, 30, 30));
        assertFalse(ContributionMath.demotionWarranted(false, 29, 30));
    }

    @Test void controlStateMachine() {
        assertEquals(ContributionMath.Control.DIRECTOR, ContributionMath.controlFor(false, false, 0, 14));
        assertEquals(ContributionMath.Control.PLAYER_LEADER, ContributionMath.controlFor(true, false, 3, 14));
        assertEquals(ContributionMath.Control.REGENCY, ContributionMath.controlFor(true, false, 14, 14));
        assertEquals(ContributionMath.Control.DIRECTOR, ContributionMath.controlFor(true, true, 0, 14)); // abdicated
    }

    @Test void expulsionVote() {
        assertTrue(ContributionMath.expulsionVoteTriggered(4, 4));
        assertFalse(ContributionMath.expulsionVoteTriggered(3, 4));
    }
}
