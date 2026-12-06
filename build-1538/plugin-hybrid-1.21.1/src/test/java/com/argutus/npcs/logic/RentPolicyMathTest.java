package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §53 government rent policy: Tyler's table as the default law,
 * per-regime effective rent (caps, the socialized fix, the
 * anarchist zero, the technocracy formula), the owner-set clamp,
 * the tax split (player landlords only, money conserved), the
 * zero-payment eviction counter, and the GUI rent ladder.
 */
class RentPolicyMathTest {
    private static final double EPS = 1e-9;

    // ------------------------------------------------------------ the table

    @Test
    void tylersTableIsTheDefaultLaw() {
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.FREE, 10, 0), RentPolicyMath.defaultPolicy("republic"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 4, 0), RentPolicyMath.defaultPolicy("fascist"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 4, 25), RentPolicyMath.defaultPolicy("monarchy"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 2, 0), RentPolicyMath.defaultPolicy("theocracy"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.SOCIALIZED, 0, 0), RentPolicyMath.defaultPolicy("collective"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.FREE, 10, 10), RentPolicyMath.defaultPolicy("oligarchy"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.UNENFORCEABLE, 0, 0), RentPolicyMath.defaultPolicy("anarchist"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 6, 0), RentPolicyMath.defaultPolicy("warband"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 3, 0), RentPolicyMath.defaultPolicy("junta"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.CAPPED, 4, 25), RentPolicyMath.defaultPolicy("feudal"));
        assertEquals(new RentPolicyMath.Policy(RentPolicyMath.Mode.FORMULA, 0, 0), RentPolicyMath.defaultPolicy("technocracy"));
    }

    @Test
    void governmentIdsAreCaseInsensitiveAndUnknownFallsBack() {
        assertEquals(RentPolicyMath.defaultPolicy("fascist"), RentPolicyMath.defaultPolicy("FASCIST"));
        assertEquals(RentPolicyMath.FALLBACK, RentPolicyMath.defaultPolicy("space-communism"));
        assertEquals(RentPolicyMath.FALLBACK, RentPolicyMath.defaultPolicy(null));
        assertEquals(RentPolicyMath.FALLBACK, RentPolicyMath.defaultPolicy(""));
    }

    @Test
    void onlyFreeAndCappedOwnersMaySet() {
        assertTrue(RentPolicyMath.ownerSettable(RentPolicyMath.defaultPolicy("republic")));
        assertTrue(RentPolicyMath.ownerSettable(RentPolicyMath.defaultPolicy("junta")));
        assertFalse(RentPolicyMath.ownerSettable(RentPolicyMath.defaultPolicy("collective")));
        assertFalse(RentPolicyMath.ownerSettable(RentPolicyMath.defaultPolicy("anarchist")));
        assertFalse(RentPolicyMath.ownerSettable(RentPolicyMath.defaultPolicy("technocracy")));
    }

    // ------------------------------------------------------------ effective rent

    @Test
    void freeRentIsOwnerSetUnderTheSanityCap() {
        var p = RentPolicyMath.defaultPolicy("republic"); // FREE cap 10
        assertEquals(7, RentPolicyMath.effectiveRent(p, 7.0, 2, 0, 0.02), EPS);
        assertEquals(10, RentPolicyMath.effectiveRent(p, 15.0, 2, 0, 0.02), EPS); // sanity cap binds
        assertEquals(0, RentPolicyMath.effectiveRent(p, 0.0, 2, 0, 0.02), EPS);  // an owner's 0 is a real 0
    }

    @Test
    void cappedRentClampsToTheGovernmentCap() {
        var p = RentPolicyMath.defaultPolicy("theocracy"); // CAPPED 2
        assertEquals(2, RentPolicyMath.effectiveRent(p, 9.0, 2, 0, 0.02), EPS);
        assertEquals(1.5, RentPolicyMath.effectiveRent(p, 1.5, 2, 0, 0.02), EPS);
        var j = RentPolicyMath.defaultPolicy("junta"); // CAPPED 3
        assertEquals(3, RentPolicyMath.effectiveRent(j, 100.0, 2, 0, 0.02), EPS);
    }

    @Test
    void unsetRentFallsBackToTheFlatDefault() {
        var p = RentPolicyMath.defaultPolicy("fascist"); // CAPPED 4, §52 default 2
        assertEquals(2, RentPolicyMath.effectiveRent(p, null, 2, 0, 0.02), EPS);
        // A default ABOVE the cap is clamped too — the cap is the law, not the suggestion.
        assertEquals(4, RentPolicyMath.effectiveRent(p, null, 9, 0, 0.02), EPS);
        // The unknown-government fallback is uncapped §52 behaviour.
        assertEquals(9, RentPolicyMath.effectiveRent(RentPolicyMath.FALLBACK, null, 9, 0, 0.02), EPS);
        assertEquals(42, RentPolicyMath.effectiveRent(RentPolicyMath.FALLBACK, 42.0, 2, 0, 0.02), EPS);
    }

    @Test
    void socializedRentIsFixedAndIgnoresTheOwner() {
        var p = RentPolicyMath.defaultPolicy("collective");
        assertEquals(1, RentPolicyMath.effectiveRent(p, null, 2, 0, 0.02), EPS);
        assertEquals(1, RentPolicyMath.effectiveRent(p, 50.0, 2, 0, 0.02), EPS);
        assertEquals(1, RentPolicyMath.effectiveRent(p, 0.0, 2, 0, 0.02), EPS);
    }

    @Test
    void anarchistRentIsUnenforceable() {
        var p = RentPolicyMath.defaultPolicy("anarchist");
        assertEquals(0, RentPolicyMath.effectiveRent(p, null, 2, 0, 0.02), EPS);
        assertEquals(0, RentPolicyMath.effectiveRent(p, 8.0, 2, 0, 0.02), EPS);
    }

    @Test
    void formulaRentDerivesFromAppraisal() {
        var p = RentPolicyMath.defaultPolicy("technocracy"); // max(1, round(appraisal × rate))
        assertEquals(2, RentPolicyMath.effectiveRent(p, null, 2, 100, 0.02), EPS);   // 100 × .02 = 2
        assertEquals(6, RentPolicyMath.effectiveRent(p, null, 2, 275, 0.02), EPS);   // round(5.5) = 6
        assertEquals(1, RentPolicyMath.effectiveRent(p, null, 2, 10, 0.02), EPS);    // round(0.2) = 0 → floored at 1
        assertEquals(1, RentPolicyMath.effectiveRent(p, null, 2, 0, 0.02), EPS);     // no appraisal → the floor
        assertEquals(2, RentPolicyMath.effectiveRent(p, 99.0, 2, 100, 0.02), EPS);   // owner-set ignored
        assertEquals(20, RentPolicyMath.effectiveRent(p, null, 2, 100, 0.20), EPS);  // the rate is config's, not law
    }

    // ------------------------------------------------------------ clamp + tax

    @Test
    void clampForSettingEnforcesTheCapAndTheFloor() {
        var p = RentPolicyMath.defaultPolicy("warband"); // CAPPED 6
        assertEquals(6, RentPolicyMath.clampForSetting(p, 6), EPS);
        assertEquals(6, RentPolicyMath.clampForSetting(p, 600), EPS);
        assertEquals(0, RentPolicyMath.clampForSetting(p, -3), EPS);
        assertEquals(2.5, RentPolicyMath.clampForSetting(p, 2.5), EPS);
        // Non-settable regimes store nothing.
        assertEquals(0, RentPolicyMath.clampForSetting(RentPolicyMath.defaultPolicy("collective"), 5), EPS);
    }

    @Test
    void taxSkimsPlayerLandlordsOnlyAndConservesMoney() {
        var s = RentPolicyMath.split(4, 25, true); // monarchy/feudal rate on a full 4 rent
        assertEquals(1, s.tax(), EPS);
        assertEquals(3, s.ownerNet(), EPS);
        // Citizen landlords are exempt in v1.
        var c = RentPolicyMath.split(4, 25, false);
        assertEquals(0, c.tax(), EPS);
        assertEquals(4, c.ownerNet(), EPS);
        // A zero rate skims nothing; a partial payment is taxed on what was PAID.
        assertEquals(0, RentPolicyMath.split(4, 0, true).tax(), EPS);
        var part = RentPolicyMath.split(1.5, 10, true);
        assertEquals(0.15, part.tax(), EPS);
        assertEquals(1.35, part.ownerNet(), EPS);
    }

    @Test
    void taxRoundingConservesEveryCent() {
        var s = RentPolicyMath.split(3.33, 25, true); // 0.8325 → tax rounds to 0.83, owner keeps the rest
        assertEquals(0.83, s.tax(), EPS);
        assertEquals(2.50, s.ownerNet(), EPS);
        assertEquals(3.33, s.tax() + s.ownerNet(), EPS);
        assertEquals(0, RentPolicyMath.split(0, 25, true).tax(), EPS);
    }

    // ------------------------------------------------------------ eviction counter

    @Test
    void missCounterCountsOnlyConsecutiveZeros() {
        assertEquals(1, RentPolicyMath.nextMissCycles(0, false));
        assertEquals(3, RentPolicyMath.nextMissCycles(2, false));
        assertEquals(0, RentPolicyMath.nextMissCycles(2, true));  // any payment resets
        assertEquals(0, RentPolicyMath.nextMissCycles(0, true));
        assertEquals(1, RentPolicyMath.nextMissCycles(-5, false)); // corrupt state heals upward from 0
    }

    @Test
    void evictionBoundaryIsExact() {
        assertFalse(RentPolicyMath.evictionDue(2, 3));
        assertTrue(RentPolicyMath.evictionDue(3, 3));
        assertTrue(RentPolicyMath.evictionDue(9, 3));
        assertFalse(RentPolicyMath.evictionDue(9, 0));  // a threshold ≤ 0 disables rehoming
        assertFalse(RentPolicyMath.evictionDue(9, -1));
        assertFalse(RentPolicyMath.evictionDue(0, 3));
    }

    // ------------------------------------------------------------ GUI ladder

    @Test
    void rentLadderCyclesCapHalfOneZeroUnset() {
        var p = RentPolicyMath.defaultPolicy("republic"); // cap 10
        assertEquals(10.0, RentPolicyMath.nextRentStep(null, p));
        assertEquals(5.0, RentPolicyMath.nextRentStep(10.0, p));
        assertEquals(1.0, RentPolicyMath.nextRentStep(5.0, p));
        assertEquals(0.0, RentPolicyMath.nextRentStep(1.0, p));
        assertNull(RentPolicyMath.nextRentStep(0.0, p));
        // An off-ladder text-set value restarts at the cap.
        assertEquals(10.0, RentPolicyMath.nextRentStep(7.0, p));
        // A small cap collapses duplicate steps: theocracy cap 2 → 2 → 1 → 0 → unset.
        var t = RentPolicyMath.defaultPolicy("theocracy");
        assertEquals(2.0, RentPolicyMath.nextRentStep(null, t));
        assertEquals(1.0, RentPolicyMath.nextRentStep(2.0, t));
        assertEquals(0.0, RentPolicyMath.nextRentStep(1.0, t));
        assertNull(RentPolicyMath.nextRentStep(0.0, t));
    }

    // ------------------------------------------------------------ §65 town-as-landlord pricing (1.5.23)

    @Test
    void directorPricesUnsetTownUnitsAtTheLawfulCap() {
        var fascist = RentPolicyMath.defaultPolicy("fascist"); // CAPPED 4
        assertEquals(4, RentPolicyMath.townRent(fascist, null, 2, 0, 0.02, true), EPS,
                "a running Director prices its own unset units at the cap");
        assertEquals(2, RentPolicyMath.townRent(fascist, null, 2, 0, 0.02, false), EPS,
                "Director off: the §52 default drifts as before");
        assertEquals(1.5, RentPolicyMath.townRent(fascist, 1.5, 2, 0, 0.02, true), EPS,
                "an owner-set rent is never overridden");
        assertEquals(0, RentPolicyMath.townRent(fascist, 0.0, 2, 0, 0.02, true), EPS,
                "an owner's deliberate 0 stands");
        var republic = RentPolicyMath.defaultPolicy("republic"); // FREE 10
        assertEquals(2, RentPolicyMath.townRent(republic, null, 2, 0, 0.02, true), EPS,
                "FREE regimes are not cap-priced — the market sets town rents there");
        var collective = RentPolicyMath.defaultPolicy("collective"); // SOCIALIZED
        assertEquals(1, RentPolicyMath.townRent(collective, null, 2, 0, 0.02, true), EPS,
                "the socialized fix is untouched");
    }
}
