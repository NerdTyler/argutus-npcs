package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PoliticsMathTest {

    @Test void personaEffectsDifferVisibly() {
        var merchant = PoliticsMath.personaEffects(PoliticsMath.Persona.MERCHANT);
        assertTrue(merchant.tollPostureMult() < 1.0);      // tolls fall
        assertTrue(merchant.companyAppetiteMult() > 1.0);  // contracts rise
        var miser = PoliticsMath.personaEffects(PoliticsMath.Persona.MISER);
        assertTrue(miser.reserveRatioDelta() > 0.15);      // hoards
        assertTrue(miser.buildCadenceMult() < 0.7);        // builds little
        var builder = PoliticsMath.personaEffects(PoliticsMath.Persona.BUILDER);
        assertTrue(builder.buildCadenceMult() > 1.2);
    }

    @Test void successionByStateForm() {
        assertEquals("election", PoliticsMath.successionMechanism("republic"));
        assertEquals("conclave", PoliticsMath.successionMechanism("theocracy"));
        assertEquals("challenge", PoliticsMath.successionMechanism("warband"));
        assertEquals("purge-or-death", PoliticsMath.successionMechanism("fascist"));
        assertEquals("rotating-spokesperson", PoliticsMath.successionMechanism("anarchist"));
    }

    @Test void coupChanceComposition() {
        double calm = PoliticsMath.coupChance("republic", 0, 0, 10, false, false, 0, 1000, "MELTING_POT", 0);
        double crisis = PoliticsMath.coupChance("republic", 4, 5, 10, true, true, 800, 1000, "MELTING_POT", 0);
        assertTrue(crisis > calm * 4); // composed pressure: dread 1.0 + strikes 1.0 + lost war 0.75 + backlash 0.5 + miser purse 0.4 = x4.65
        // juntas churn more than monarchies at equal pressure
        assertTrue(PoliticsMath.coupChance("junta", 0, 0, 10, false, false, 0, 1000, "X", 0)
                > PoliticsMath.coupChance("monarchy", 0, 0, 10, false, false, 0, 1000, "X", 0));
        // ethnostate cohesion damps
        assertTrue(PoliticsMath.coupChance("junta", 2, 0, 10, false, false, 0, 1000, "ETHNOSTATE", 0)
                < PoliticsMath.coupChance("junta", 2, 0, 10, false, false, 0, 1000, "MELTING_POT", 0));
        // foreign funding adds pressure
        assertTrue(PoliticsMath.coupChance("junta", 0, 0, 10, false, false, 0, 1000, "X", 1000)
                > PoliticsMath.coupChance("junta", 0, 0, 10, false, false, 0, 1000, "X", 0));
        assertTrue(PoliticsMath.coupChance("junta", 9, 10, 10, true, true, 5000, 1000, "X", 5000) <= 0.5);
    }

    @Test void coupOutcomesByMargin() {
        assertEquals(PoliticsMath.CoupOutcome.SUCCESS, PoliticsMath.coupOutcome(0.01, 0.1));
        assertEquals(PoliticsMath.CoupOutcome.CIVIL_WAR, PoliticsMath.coupOutcome(0.08, 0.1));
        assertEquals(PoliticsMath.CoupOutcome.FAILED, PoliticsMath.coupOutcome(0.5, 0.1));
    }

    @Test void splitShareMath() {
        int[] s = PoliticsMath.splitShares(20, 12, 0.4);
        assertEquals(8, s[0]);
        assertEquals(4, s[1]); // claims share is discounted (edge claims)
        int[] capped = PoliticsMath.splitShares(3, 2, 0.9);
        assertTrue(capped[0] <= 2); // the parent always keeps at least one citizen/claim
        assertTrue(capped[1] <= 1);
        assertTrue(PoliticsMath.peaceChance(1.0) > PoliticsMath.peaceChance(0.0));
    }

    @Test void diplomacyAndKinshipLock() {
        assertTrue(PoliticsMath.kinshipLocked(true, "elf", true, "demon"));
        assertFalse(PoliticsMath.kinshipLocked(true, "elf", true, "elf"));
        assertFalse(PoliticsMath.kinshipLocked(true, "elf", false, "demon"));
        double friendly = PoliticsMath.diplomacyScore(5000, 3, 1, true);
        double hostile = PoliticsMath.diplomacyScore(0, -4, 0, false);
        assertTrue(friendly > hostile);
        assertTrue(PoliticsMath.fullPactEligible(80, true, 70));
        assertFalse(PoliticsMath.fullPactEligible(80, false, 70)); // incompatible governments: no offensive pact
        assertFalse(PoliticsMath.fullPactEligible(50, true, 70));
    }
}
