package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 §25.12 mandatory tests: loop ordering, brake behavior, seed-state shape, NEVER-list absence. */
class GrowthLoopMathTest {

    private static GrowthLoopMath.Dashboard dash(int citizens, int beds, int foodDays, int unemployed,
                                                 double treasury, double floor, int claims, int cap, boolean deficit) {
        return new GrowthLoopMath.Dashboard(citizens, beds, foodDays, unemployed, treasury, floor, claims, cap, deficit, false, Integer.MAX_VALUE);
    }

    @Test void noClaimPurchaseWhileFoodBelowReserve() {
        // Food 2d < reserve 5d: territory must NOT appear even on an expansion day with money and pressure.
        var d = dash(12, 14, 2, 0, 5000, 500, 3, 10, false);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.SECURE_FOOD), "food security runs first");
        assertTrue(plan.pauseReasons().stream().anyMatch(r -> r.contains("claim") || r.contains("food")));
    }

    @Test void noRecruitmentPushWhileBedsBelowCitizens() {
        // Beds 5 < citizens 8, food fine: population step must NOT appear; housing must.
        var d = dash(8, 5, 9, 0, 5000, 500, 2, 10, false);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.SECURE_HOUSING));
        assertTrue(plan.pauseReasons().stream().anyMatch(r -> r.contains("beds")));
    }

    @Test void noRecruitmentWhileFoodBelowReserveEither() {
        var d = dash(4, 9, 1, 0, 5000, 500, 1, 10, false);
        var plan = GrowthLoopMath.decide(d, false, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 12, 5, true, 50);
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertEquals(GrowthLoopMath.Step.SECURE_FOOD, plan.steps().get(0), "loop order: food first, always");
    }

    @Test void healthyTownGrowsInOrder() {
        var d = dash(6, 9, 8, 2, 5000, 500, 2, 10, false);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.ASSIGN_JOBS));
        assertTrue(plan.steps().indexOf(GrowthLoopMath.Step.GROW_POPULATION)
                < plan.steps().indexOf(GrowthLoopMath.Step.ASSIGN_JOBS), "population before jobs (loop order)");
    }

    @Test void brakeUnderTreasuryDeficitForcesConsolidation() {
        // Treasury below the reserve floor: ONLY food/housing fixes may run — no population, jobs still fix-only, no territory.
        var d = dash(8, 6, 2, 3, 100, 500, 2, 10, false);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertTrue(plan.consolidationMode());
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.FOUND_STATE_COMPANY));
        assertTrue(plan.pauseReasons().stream().anyMatch(r -> r.contains("reserve floor")));
    }

    @Test void brakeUnderFoodDeficitPausesExpansion() {
        var d = dash(10, 12, 0, 0, 5000, 500, 3, 10, true);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertTrue(plan.consolidationMode());
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.SECURE_FOOD));
    }

    @Test void unemploymentBrakePausesClaimsButNotJobs() {
        var d = dash(10, 12, 8, 6, 5000, 500, 3, 10, false);
        var plan = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.ASSIGN_JOBS), "jobs step runs to lift the brake");
    }

    @Test void playerFactionClaimsAreQueuedNeverBought() {
        // The mirror invariant: at ANY mandate/posture a player faction's plan contains QUEUE_CLAIM, never a purchase step.
        var d = dash(12, 14, 9, 0, 9000, 500, 3, 30, false);
        for (var m : FactionDirectorMath.Mandate.values()) {
            for (var post : GrowthLoopMath.Posture.values()) {
                var plan = GrowthLoopMath.decide(d, false, m, post, 20, 5, true, 50);
                assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY),
                        "player faction must never auto-buy claims at mandate " + m + " posture " + post);
            }
        }
        var viceroyGrow = GrowthLoopMath.decide(d, false, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 20, 5, true, 50);
        assertTrue(viceroyGrow.steps().contains(GrowthLoopMath.Step.QUEUE_CLAIM));
    }

    @Test void advisorOnlyReports() {
        var d = dash(4, 3, 1, 2, 5000, 500, 1, 30, false);
        var plan = GrowthLoopMath.decide(d, false, FactionDirectorMath.Mandate.ADVISOR,
                GrowthLoopMath.Posture.GROW, 12, 5, true, 50);
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.REPORT_ONLY));
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.FOUND_STATE_COMPANY));
    }

    @Test void offMandateDoesNothing() {
        var d = dash(4, 9, 9, 0, 5000, 500, 1, 30, false);
        var plan = GrowthLoopMath.decide(d, false, FactionDirectorMath.Mandate.OFF,
                GrowthLoopMath.Posture.GROW, 12, 5, true, 50);
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertTrue(plan.pauseReasons().stream().anyMatch(r -> r.contains("OFF")));
    }

    @Test void npcExpansionRespectsIntervalAndCap() {
        var d = dash(12, 14, 9, 0, 9000, 500, 3, 10, false);
        var notExpansionDay = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, false, 50);
        assertFalse(notExpansionDay.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        var atCap = GrowthLoopMath.decide(dash(12, 14, 9, 0, 9000, 500, 10, 10, false), true,
                FactionDirectorMath.Mandate.VICEROY, GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertFalse(atCap.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
        var ok = GrowthLoopMath.decide(d, true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50);
        assertTrue(ok.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY));
    }

    @Test void seedStateShape() {
        // SEEDED SMALL: founder + seed-population (default 5) = 6, under the citizen cap 15, at Seedling stage.
        assertTrue(GrowthLoopMath.seedShapeValid(6, 5, 15));
        assertFalse(GrowthLoopMath.seedShapeValid(16, 5, 15), "a full-grown seed is not a seed");
        assertFalse(GrowthLoopMath.seedShapeValid(1, 5, 15), "a lone founder with no citizens is not a town");
        assertEquals(GrowthLoopMath.Stage.SEEDLING, GrowthLoopMath.stageFor(3, 5, 10, 20));
        assertEquals(GrowthLoopMath.Stage.HAMLET, GrowthLoopMath.stageFor(6, 5, 10, 20));
        // Locked handicap numbers (SPEC SS25): 1/3 claims, x0.7 cadence, cap 15, interval 3.
        var h = FactionDirectorMath.Handicap.defaults(20);
        assertEquals(15, h.citizenCap());
        assertEquals(0.7, h.buildCadenceMult(), 1e-9);
        assertEquals(3, h.expansionIntervalDays());
        assertEquals(10, FactionDirectorMath.npcClaimCap(30, h), "claim cap ~1/3 of player cap");
    }

    @Test void neverListEnforcedByAbsence() {
        assertTrue(GrowthLoopMath.vocabularyIsClean(), "Director vocabulary must contain no NEVER-list action");
        for (var a : FactionDirectorMath.Action.values()) {
            if (FactionDirectorMath.neverAllowed(a)) {
                for (var m : FactionDirectorMath.Mandate.values()) assertFalse(FactionDirectorMath.mandateAllows(m, a));
                assertFalse(FactionDirectorMath.npcFactionAllowed(a));
            }
        }
        // The NEVER list itself is the spec's: war, nationalization, government change, dismiss/kill.
        assertTrue(FactionDirectorMath.neverAllowed(FactionDirectorMath.Action.DECLARE_WAR));
        assertTrue(FactionDirectorMath.neverAllowed(FactionDirectorMath.Action.NATIONALIZE));
        assertTrue(FactionDirectorMath.neverAllowed(FactionDirectorMath.Action.CHANGE_GOVERNMENT));
        assertTrue(FactionDirectorMath.neverAllowed(FactionDirectorMath.Action.DISMISS_NPC));
    }

    @Test void stateCompanyFlavorAndAsymmetry() {
        assertEquals("state enterprise", GrowthLoopMath.stateCompanyForm("fascist"));
        assertEquals("co-op", GrowthLoopMath.stateCompanyForm("collective"));
        assertEquals("military supplier", GrowthLoopMath.stateCompanyForm("junta"));
        assertEquals("temple workshop", GrowthLoopMath.stateCompanyForm("theocracy"));
        assertEquals("crown company", GrowthLoopMath.stateCompanyForm("monarchy"));
        assertEquals("household company", GrowthLoopMath.stateCompanyForm("feudal"));
        assertEquals("certified firm", GrowthLoopMath.stateCompanyForm("technocracy"));
        assertNull(GrowthLoopMath.stateCompanyForm("republic"), "Republic directors manage charters, never found");
        assertNull(GrowthLoopMath.stateCompanyForm("oligarchy"));
        assertNull(GrowthLoopMath.stateCompanyForm("anarchist"));
        assertEquals(FactionDirectorMath.Mandate.STEWARD, FactionDirectorMath.mandateCap("anarchist"));
    }

    @Test void reserveFloorAndFoodReserveMath() {
        assertEquals(350, GrowthLoopMath.reserveFloor(1000, 0.35, 100), 1e-9);
        assertEquals(100, GrowthLoopMath.reserveFloor(100, 0.35, 100), 1e-9);
        assertEquals(50, GrowthLoopMath.foodReserveUnits(5, 2, 5));
    }

    // ------------------------------------------------------------ §65 runway gate (1.5.23)

    private static GrowthLoopMath.Dashboard dashRunway(int runwayDays) {
        // A healthy town in every other respect: food at reserve, beds ahead,
        // some unemployed to absorb, money in hand, above its floor.
        return new GrowthLoopMath.Dashboard(12, 14, 9, 3, 5000, 500, 3, 10, false, false, runwayDays);
    }

    @Test void shortRunwayPausesExpansionButKeepsTheIncomeBase() {
        var plan = GrowthLoopMath.decide(dashRunway(5), true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50, 30);
        assertTrue(plan.runwayMode(), "the plan is a runway plan");
        assertFalse(plan.consolidationMode(), "runway mode is not consolidation — the town is above its floor");
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.ASSIGN_JOBS), "jobs run — they are the income base");
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.FOUND_STATE_COMPANY), "state companies run — income base");
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION), "recruitment waits for the buffer");
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.EXPAND_TERRITORY), "territory waits for the buffer");
        assertFalse(plan.steps().contains(GrowthLoopMath.Step.QUEUE_INSTITUTION), "institutions wait for the buffer");
        assertTrue(plan.pauseReasons().stream().anyMatch(r -> r.contains("runway")), "the pause names the runway");
    }

    @Test void longRunwayLeavesThePlanUntouched() {
        var plan = GrowthLoopMath.decide(dashRunway(Integer.MAX_VALUE), true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50, 30);
        assertFalse(plan.runwayMode());
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.QUEUE_INSTITUTION));
    }

    @Test void runwayGateDisabledAtZeroThreshold() {
        var plan = GrowthLoopMath.decide(dashRunway(0), true, FactionDirectorMath.Mandate.VICEROY,
                GrowthLoopMath.Posture.GROW, 15, 5, true, 50, 0);
        assertFalse(plan.runwayMode(), "a threshold of 0 disables the §65 gate entirely");
        assertTrue(plan.steps().contains(GrowthLoopMath.Step.GROW_POPULATION));
    }
}
