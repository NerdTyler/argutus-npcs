package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** §90.2 unions/guilds pure math (1.5.53). */
class UnionGuildMathTest {
    @Test void treatmentTable() {
        assertEquals("absorbed", UnionGuildMath.treatment("collective"));
        assertEquals("banned", UnionGuildMath.treatment("junta"));
        assertEquals("protected", UnionGuildMath.treatment("republic"));
        assertEquals("bribed", UnionGuildMath.treatment("oligarchy"));
        assertEquals("chartered", UnionGuildMath.treatment("feudal"));
        assertEquals("syndicate-free", UnionGuildMath.treatment("anarchist"));
        assertTrue(UnionGuildMath.undergroundOrganizing("junta"));
        assertTrue(UnionGuildMath.undergroundOrganizing("fascist"));
        assertFalse(UnionGuildMath.undergroundOrganizing("republic"));
    }
    @Test void bargainingDemandRisesWithArrearsFallsWithContentment() {
        double angry = UnionGuildMath.bargainingDemandPct(10, 3, 0, 10, 40);
        double content = UnionGuildMath.bargainingDemandPct(10, 0, 7, 10, 40);
        assertTrue(angry > content);
        assertTrue(UnionGuildMath.bargainingDemandPct(10, 99, 0, 99, 40) <= 40); // cap
    }
    @Test void employerAcceptsWhenAffordableOrStrikeCostsMore() {
        assertTrue(UnionGuildMath.employerAccepts(20, 10, 100000, 100, false));
        assertFalse(UnionGuildMath.employerAccepts(20, 10, 10, 100, false));
        assertTrue(UnionGuildMath.employerAccepts(20, 10, 100, 100, true)); // 7x raise=70 covered
        assertTrue(UnionGuildMath.employerAccepts(10, 10, 0, 100, false)); // no raise asked
    }
    @Test void coordinatedStrikeShare() {
        assertTrue(UnionGuildMath.coordinatedStrike(2, 4, 0.5));
        assertFalse(UnionGuildMath.coordinatedStrike(1, 4, 0.5));
        assertFalse(UnionGuildMath.coordinatedStrike(0, 0, 0.5));
    }
    @Test void endorsementEffectCapped() {
        assertTrue(UnionGuildMath.endorsementEffect(20, 40, 1000, 1.0) > 0.5);
        assertEquals(1.0, UnionGuildMath.endorsementEffect(40, 40, 100000, 1.0), 0.001);
        assertEquals(0, UnionGuildMath.endorsementEffect(0, 40, 0, 1.0), 0.001);
    }
    @Test void guildQualityMarkAndFees() {
        assertTrue(UnionGuildMath.qualityMarkEligible(7, 0, 5, 3));
        assertFalse(UnionGuildMath.qualityMarkEligible(7, 10, 5, 3)); // arrears
        assertFalse(UnionGuildMath.qualityMarkEligible(3, 0, 5, 3));  // not contented
        assertTrue(UnionGuildMath.guildEntryFee(100, true) > UnionGuildMath.guildEntryFee(100, false));
        assertEquals(0.05, UnionGuildMath.qualityContractBonus(true, 0.05), 0.001);
        assertEquals(0, UnionGuildMath.qualityContractBonus(false, 0.05), 0.001);
    }
    @Test void apprenticeshipAndMonopoly() {
        assertTrue(UnionGuildMath.apprenticeshipGain(5, true) > UnionGuildMath.apprenticeshipGain(5, false));
        assertEquals(0, UnionGuildMath.apprenticeshipGain(0, true), 0.001);
        assertTrue(UnionGuildMath.monopolyBlocks("feudal", true, false));
        assertFalse(UnionGuildMath.monopolyBlocks("feudal", true, true)); // fee paid
        assertFalse(UnionGuildMath.monopolyBlocks("republic", true, false));
    }
    @Test void treasuryAndCounterplayPricing() {
        assertEquals(90, UnionGuildMath.treasuryAfter(100, 20, 25, 5), 0.001);
        assertEquals(0, UnionGuildMath.treasuryAfter(10, 0, 50, 0), 0.001);
        assertTrue(UnionGuildMath.leaderBribeScale("oligarchy") < UnionGuildMath.leaderBribeScale("collective"));
        assertTrue(UnionGuildMath.lockoutGrievance(10, 3) > 0);
    }
}
