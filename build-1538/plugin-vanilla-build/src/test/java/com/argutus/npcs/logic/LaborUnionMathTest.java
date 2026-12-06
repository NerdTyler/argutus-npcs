package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §57 labour unions: Tyler's government matrix as the default
 * law, formation/strike permission by regime, the dissatisfaction
 * trigger, the feudal charter split, dues/premium splits (money
 * conserved), the technocracy council premium, the arrears →
 * strike counter, stipends, and the contentment track behind the
 * production multiplier. (NOT §28.13's dynastic UnionMath — that
 * class is untouched.)
 */
class LaborUnionMathTest {
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ the matrix

    @Test
    void tylersMatrixIsTheDefaultLaw() {
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.FULL, 25), LaborUnionMath.defaultPolicy("republic"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.FULL, 35), LaborUnionMath.defaultPolicy("anarchist"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.STATE, 15), LaborUnionMath.defaultPolicy("collective"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.COUNCIL, 0), LaborUnionMath.defaultPolicy("technocracy"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.GUILD, 15), LaborUnionMath.defaultPolicy("theocracy"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.CHARTERED, 20), LaborUnionMath.defaultPolicy("monarchy"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.CHARTERED, 20), LaborUnionMath.defaultPolicy("feudal"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.WEAK, 10), LaborUnionMath.defaultPolicy("oligarchy"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.SYNDICATE, 0), LaborUnionMath.defaultPolicy("fascist"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.BANNED, 0), LaborUnionMath.defaultPolicy("junta"));
        assertEquals(new LaborUnionMath.Policy(LaborUnionMath.Mode.NONE, 0), LaborUnionMath.defaultPolicy("warband"));
        assertEquals(LaborUnionMath.FALLBACK, LaborUnionMath.defaultPolicy("unknown-gov"));
        assertEquals(LaborUnionMath.FALLBACK, LaborUnionMath.defaultPolicy(null));
    }

    @Test
    void formationAndStrikePermissionFollowTheRegime() {
        for (String gov : new String[]{"republic", "anarchist", "collective", "technocracy", "theocracy", "monarchy", "feudal", "oligarchy"})
            assertTrue(LaborUnionMath.formationAllowed(LaborUnionMath.defaultPolicy(gov)), gov);
        for (String gov : new String[]{"fascist", "junta", "warband"})
            assertFalse(LaborUnionMath.formationAllowed(LaborUnionMath.defaultPolicy(gov)), gov);
        // Strikes: independent, council, chartered and weak locals strike; state unions and guilds never do.
        for (String gov : new String[]{"republic", "anarchist", "technocracy", "monarchy", "feudal", "oligarchy"})
            assertTrue(LaborUnionMath.canStrike(LaborUnionMath.defaultPolicy(gov)), gov);
        for (String gov : new String[]{"collective", "theocracy", "fascist", "junta", "warband"})
            assertFalse(LaborUnionMath.canStrike(LaborUnionMath.defaultPolicy(gov)), gov);
    }

    // ------------------------------------------------------------ formation trigger + charter

    @Test
    void formationNeedsADissatisfactionTrigger() {
        assertTrue(LaborUnionMath.formationTriggered(true, 100, 15, 0.99, 0.1));   // arrears last cycle
        assertTrue(LaborUnionMath.formationTriggered(false, 14.99, 15, 0.99, 0.1)); // purses below the threshold
        assertTrue(LaborUnionMath.formationTriggered(false, 100, 15, 0.05, 0.1));   // the seeded chance lands
        assertFalse(LaborUnionMath.formationTriggered(false, 100, 15, 0.5, 0.1));   // content + solvent + no roll: no local
        assertFalse(LaborUnionMath.formationTriggered(false, 15, 15, 0.5, 0.1));    // at the threshold is not below it
    }

    @Test
    void seededRollIsDeterministicAndInRange() {
        double a = LaborUnionMath.seededRoll("town|miner|42");
        assertEquals(a, LaborUnionMath.seededRoll("town|miner|42"), EPS);
        assertTrue(a >= 0 && a < 1);
    }

    @Test
    void feudalCharterSplitsTheFeeProRataAndConservesIt() {
        var split = LaborUnionMath.charterCharges(new double[]{100, 50, 50}, 50);
        assertTrue(split.affordable());
        assertEquals(25.0, split.charges()[0], EPS);
        assertEquals(12.5, split.charges()[1], EPS);
        assertEquals(12.5, split.charges()[2], EPS);
        double sum = 0;
        for (double c : split.charges()) sum += c;
        assertEquals(50.0, sum, EPS); // the fee is conserved exactly
        // Purses that cannot cover the fee: formation waits.
        assertFalse(LaborUnionMath.charterCharges(new double[]{10, 10}, 50).affordable());
        // A zero fee is always affordable and charges nothing.
        var free = LaborUnionMath.charterCharges(new double[]{0, 0}, 0);
        assertTrue(free.affordable());
        assertEquals(0.0, free.charges()[0], EPS);
    }

    // ------------------------------------------------------------ splits

    @Test
    void duesAndPremiumsAreWageFractions() {
        assertEquals(0.5, LaborUnionMath.duesOf(10, 5), EPS);       // 5% dues on a 10 wage
        assertEquals(2.5, LaborUnionMath.premiumOf(10, 25), EPS);    // republic premium
        assertEquals(3.5, LaborUnionMath.premiumOf(10, 35), EPS);    // anarchist premium
        assertEquals(0.0, LaborUnionMath.duesOf(0, 5), EPS);
        assertEquals(0.0, LaborUnionMath.premiumOf(10, 0), EPS);
    }

    @Test
    void collectivePremiumSplitsHalfWagesHalfPoolConserving() {
        var s = LaborUnionMath.collectiveSplit(15);
        assertEquals(7.5, s.toWages(), EPS);
        assertEquals(7.5, s.toPool(), EPS);
        var odd = LaborUnionMath.collectiveSplit(10.01);
        assertEquals(10.01, odd.toWages() + odd.toPool(), EPS); // odd cents conserve too
    }

    @Test
    void councilPremiumFloatsWithProfitableDays() {
        assertEquals(10, LaborUnionMath.councilPremiumPct(0.0));        // no profitable days: the floor premium
        assertEquals(30, LaborUnionMath.councilPremiumPct(1.0));        // a perfect week: the ceiling
        assertEquals(20, LaborUnionMath.councilPremiumPct(0.5));
        assertEquals(21, LaborUnionMath.councilPremiumPct(4.0 / 7.0));  // 10 + 20×(4/7) = 21.43 → 21
        assertEquals(30, LaborUnionMath.councilPremiumPct(2.0));        // out-of-range fractions clamp
        var council = LaborUnionMath.defaultPolicy("technocracy");
        assertEquals(20, LaborUnionMath.premiumPctFor(council, 0.5));
        // Fixed policies ignore profitability.
        assertEquals(25, LaborUnionMath.premiumPctFor(LaborUnionMath.defaultPolicy("republic"), 0.0));
    }

    // ------------------------------------------------------------ strike & contentment

    @Test
    void arrearsCounterAndStrikeTrigger() {
        assertEquals(1, LaborUnionMath.nextArrearsDays(0, false));
        assertEquals(3, LaborUnionMath.nextArrearsDays(2, false));
        assertEquals(0, LaborUnionMath.nextArrearsDays(2, true)); // one fully-paid day clears the track
        var republic = LaborUnionMath.defaultPolicy("republic");
        assertFalse(LaborUnionMath.strikeDue(1, 2, republic));
        assertTrue(LaborUnionMath.strikeDue(2, 2, republic));     // two consecutive arrears days: strike
        // A guild can be in arrears forever and never strike.
        assertFalse(LaborUnionMath.strikeDue(99, 2, LaborUnionMath.defaultPolicy("theocracy")));
        assertFalse(LaborUnionMath.strikeDue(99, 2, LaborUnionMath.defaultPolicy("collective")));
    }

    @Test
    void stipendIsHalfTheBaseWage() {
        assertEquals(5.0, LaborUnionMath.stipendOf(10), EPS);
        assertEquals(12.5, LaborUnionMath.stipendOf(25), EPS);
        assertEquals(0.0, LaborUnionMath.stipendOf(0), EPS);
    }

    @Test
    void contentmentNeedsSevenSettledDaysAndDrivesTheMultiplier() {
        assertEquals(1, LaborUnionMath.nextContentDays(0, true, false));
        assertEquals(7, LaborUnionMath.nextContentDays(6, true, false));
        assertEquals(0, LaborUnionMath.nextContentDays(6, false, false)); // a missed premium resets the run
        assertEquals(0, LaborUnionMath.nextContentDays(6, true, true));   // strike days never count
        assertFalse(LaborUnionMath.contented(6));
        assertTrue(LaborUnionMath.contented(7));
        assertEquals(0.0, LaborUnionMath.productionMultiplier(true, 30), EPS);  // striking: halted, however contented before
        assertEquals(1.1, LaborUnionMath.productionMultiplier(false, 7), EPS);
        assertEquals(1.0, LaborUnionMath.productionMultiplier(false, 3), EPS);
    }

    @Test
    void syndicateWageFloorIsATenthOnTop() {
        assertEquals(1.10, LaborUnionMath.SYNDICATE_WAGE_MULT, EPS);
    }
}
