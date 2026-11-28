package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 9 wave 4 (SPEC §29.8): strength/quality, caps, quote, payroll machine, exhaustion, reputation, standing, succession, viability. */
class MercenaryMathTest {

    private static MercenaryMath.Soldier s(String key, MercenaryMath.Rank rank, int battles, boolean vet, boolean deserter) {
        return new MercenaryMath.Soldier(key, rank, 3, battles, vet, deserter);
    }

    private static MercenaryMath.Tuning tuning() {
        return new MercenaryMath.Tuning(10, 0.5, 0.02, 0.25, 0.5, 0.5, 1.0, 500, 4, 0.25, 0.25, 20, 0.5);
    }

    @Test void strengthWeightsRankVeteransAndDeserters() {
        var recruit = s("a", MercenaryMath.Rank.RECRUIT, 0, false, false);
        var captain = s("b", MercenaryMath.Rank.CAPTAIN, 10, true, false);
        assertTrue(MercenaryMath.soldierStrength(captain) > MercenaryMath.soldierStrength(recruit) * 1.5);
        var deserter = s("c", MercenaryMath.Rank.CAPTAIN, 10, true, true);
        assertTrue(MercenaryMath.soldierStrength(deserter) < MercenaryMath.soldierStrength(captain),
                "a band of oath-breakers prices like one");
        assertEquals(0, MercenaryMath.effectiveStrength(List.of()), 0.001);
        assertEquals(MercenaryMath.soldierStrength(recruit) + MercenaryMath.soldierStrength(captain),
                MercenaryMath.effectiveStrength(List.of(recruit, captain)), 0.01);
    }

    @Test void qualityIsDerivedNotAssigned() {
        var green = List.of(s("a", MercenaryMath.Rank.RECRUIT, 0, false, false), s("b", MercenaryMath.Rank.RECRUIT, 0, false, false));
        var elite = List.of(s("a", MercenaryMath.Rank.SERGEANT, 12, true, false), s("b", MercenaryMath.Rank.CAPTAIN, 15, true, false));
        var cap = s("cap", MercenaryMath.Rank.CAPTAIN, 15, true, false);
        assertTrue(MercenaryMath.qualityOf(elite, cap) > MercenaryMath.qualityOf(green, green.get(0)) + 30);
        assertEquals("RAW", MercenaryMath.qualityBand(5));
        assertEquals("ELITE", MercenaryMath.qualityBand(80));
        var tainted = List.of(s("a", MercenaryMath.Rank.SERGEANT, 12, true, true), s("b", MercenaryMath.Rank.CAPTAIN, 15, true, true));
        assertTrue(MercenaryMath.qualityOf(tainted, cap) < MercenaryMath.qualityOf(elite, cap));
    }

    @Test void sizeBandsAndRosterCaps() {
        assertEquals("SKIRMISH", MercenaryMath.sizeBand(6, 8, 20));
        assertEquals("COMPANY", MercenaryMath.sizeBand(9, 8, 20));
        assertEquals("LEGION", MercenaryMath.sizeBand(21, 8, 20));
        assertEquals(8, MercenaryMath.rosterCapFor("SKIRMISH", 8, 20, 40));
        assertEquals(40, MercenaryMath.rosterCapFor("LEGION", 8, 20, 40));
    }

    @Test void capForComposesAllThreeCapsAndNamesTheBindingOne() {
        var t = tuning();
        // own muster 100 -> hirer fraction allows 50; population 10 -> 5 binds.
        var r = MercenaryMath.capFor(100, 10, 0, 0, t);
        assertTrue(r.legal());
        assertEquals(5, r.headroom(), 0.01);
        assertEquals("POPULATION_FRACTION", r.binding());
        // server cap nearly full binds.
        var r2 = MercenaryMath.capFor(1000, 1000, 0, 499, t);
        assertEquals("SERVER_CAP", r2.binding());
        assertEquals(1, r2.headroom(), 0.01);
        // already at the hirer fraction: nothing more may sign.
        var r3 = MercenaryMath.capFor(100, 1000, 50, 0, t);
        assertFalse(r3.legal());
        assertEquals("HIRER_FRACTION", r3.binding());
    }

    @Test void warHostMajorityIsStrict() {
        assertTrue(MercenaryMath.warHostLegal(49, 51));
        assertFalse(MercenaryMath.warHostLegal(50, 50), "equality is a majority of the rented kind — illegal");
        assertFalse(MercenaryMath.warHostLegal(60, 40));
        assertFalse(MercenaryMath.warHostLegal(0, 0));
    }

    @Test void quoteIsReproducibleAndReputationPriced() {
        var roster = List.of(s("a", MercenaryMath.Rank.PRIVATE, 2, false, false),
                s("b", MercenaryMath.Rank.SERGEANT, 6, true, false),
                s("c", MercenaryMath.Rank.PRIVATE, 1, false, false));
        var cap = s("cap", MercenaryMath.Rank.CAPTAIN, 8, true, false);
        var q1 = MercenaryMath.quote(roster, cap, MercenaryMath.ContractType.GARRISON, 10, 80, tuning());
        var q2 = MercenaryMath.quote(roster, cap, MercenaryMath.ContractType.GARRISON, 10, 80, tuning());
        assertEquals(q1, q2, "the board's price is the price — same inputs, same number");
        assertTrue(q1.dailyWage() > 30, "rank weights lift the wage above raw headcount x base");
        assertEquals(q1.dailyWage() * 10 * 0.25, q1.signing(), 0.02, "signing = 0.25 of term wages for an honest hirer");
        var stiff = MercenaryMath.quote(roster, cap, MercenaryMath.ContractType.GARRISON, 10, 10, tuning());
        assertTrue(stiff.signingFractionUsed() > q1.signingFractionUsed(), "defaulters post more skin");
        assertEquals(q1.dailyWage(), stiff.dailyWage(), 0.001, "wages do not change — only the signing fraction does");
    }

    @Test void bodyguardDetachmentIsCappedAndOutsideWarMath() {
        var big = new java.util.ArrayList<MercenaryMath.Soldier>();
        for (int i = 0; i < 12; i++) big.add(s("s" + i, MercenaryMath.Rank.PRIVATE, 0, false, false));
        var cap = s("cap", MercenaryMath.Rank.CAPTAIN, 0, true, false);
        var guard = MercenaryMath.quote(big, cap, MercenaryMath.ContractType.BODYGUARD, 5, 80, tuning());
        var field = MercenaryMath.quote(big, cap, MercenaryMath.ContractType.FIELD_SERVICE, 5, 80, tuning());
        assertTrue(guard.dailyWage() < field.dailyWage(), "bodyguard bills only the capped detachment");
        assertTrue(MercenaryMath.ContractType.BODYGUARD.warHostExempt());
        assertFalse(MercenaryMath.ContractType.FIELD_SERVICE.warHostExempt());
    }

    @Test void payrollMachineWarnsThenVoidsAndAccruesDebt() {
        var step1 = MercenaryMath.payrollStep(MercenaryMath.ContractState.ACTIVE, false, 0, 100);
        assertEquals(MercenaryMath.ContractState.WARNING, step1.next());
        assertEquals(0, step1.debtAccrued(), 0.001, "one miss warns — no debt yet");
        var step2 = MercenaryMath.payrollStep(step1.next(), false, step1.missedDays(), 100);
        assertEquals(MercenaryMath.ContractState.VOID, step2.next());
        assertEquals(200, step2.debtAccrued(), 0.001, "the two missed days become a ledger debt");
        var cured = MercenaryMath.payrollStep(MercenaryMath.ContractState.WARNING, true, 1, 100);
        assertEquals(MercenaryMath.ContractState.ACTIVE, cured.next());
        assertEquals(0, cured.missedDays());
        var terminal = MercenaryMath.payrollStep(MercenaryMath.ContractState.VOID, false, 2, 100);
        assertEquals(MercenaryMath.ContractState.VOID, terminal.next(), "void is terminal — no fighting on credit");
    }

    @Test void exhaustionWeightsMercenariesAtTheConfigFraction() {
        assertEquals(1.0, MercenaryMath.exhaustionWeight("SOLDIER", 0.25), 0.001);
        assertEquals(0.25, MercenaryMath.exhaustionWeight("MERCENARY_SOLDIER", 0.25), 0.001);
        assertEquals(0.75, MercenaryMath.exhaustionWeight("MERCENARY_CAPTAIN", 0.25), 0.001);
        assertEquals(3.0, MercenaryMath.exhaustionWeight("CAPTAIN", 0.25), 0.001);
        assertEquals(0, MercenaryMath.exhaustionWeight("GHOST", 0.25), 0.001);
    }

    @Test void epithetsAreEarnedFromTheRecord() {
        assertEquals("the Unbroken", MercenaryMath.epithetFor(2, 3, 0, 0));
        assertEquals("the Twice-Paid", MercenaryMath.epithetFor(8, 2, 5, 0));
        assertEquals("the Proven", MercenaryMath.epithetFor(4, 1, 2, 0));
        assertEquals("", MercenaryMath.epithetFor(1, 0, 0, 0));
        assertTrue(MercenaryMath.reputationScore(10, 10, 5, 0, 0) > MercenaryMath.reputationScore(10, 2, 0, 0, 0));
    }

    @Test void employerReputationStepsAndFloorRefuses() {
        assertEquals(55, MercenaryMath.employerReputationStep(50, MercenaryMath.EmployerEvent.CONTRACT_HONORED), 0.001);
        assertEquals(25, MercenaryMath.employerReputationStep(50, MercenaryMath.EmployerEvent.DEFAULT), 0.001);
        assertEquals(100, MercenaryMath.employerReputationStep(99, MercenaryMath.EmployerEvent.CONTRACT_HONORED), 0.001);
        assertTrue(MercenaryMath.employerRefused(10, tuning()));
        assertFalse(MercenaryMath.employerRefused(50, tuning()));
    }

    @Test void captainEvaluationRefusesWithReasonsNeverSilently() {
        var t = tuning();
        assertNotNull(MercenaryMath.captainEvaluate(true, 90, t, MercenaryMath.ContractType.GARRISON, 20, 0, true),
                "contract-loyal: a contracted band cannot be hired away");
        assertTrue(MercenaryMath.captainEvaluate(true, 90, t, MercenaryMath.ContractType.GARRISON, 20, 0, true)
                .startsWith("ALREADY_CONTRACTED"));
        assertTrue(MercenaryMath.captainEvaluate(false, 5, t, MercenaryMath.ContractType.GARRISON, 20, 0, true)
                .startsWith("EMPLOYER_DEFAULTS"));
        assertTrue(MercenaryMath.captainEvaluate(false, 90, t, MercenaryMath.ContractType.FIELD_SERVICE, 20, 0, false)
                .startsWith("ILLEGAL_WAR"));
        assertTrue(MercenaryMath.captainEvaluate(false, 90, t, MercenaryMath.ContractType.FIELD_SERVICE, 10, 30, true)
                .startsWith("SUICIDAL_POSTING"));
        assertNull(MercenaryMath.captainEvaluate(false, 90, t, MercenaryMath.ContractType.GARRISON, 20, 0, true));
    }

    @Test void standingStepsDesertionZeroesAndRecordsPriceIn() {
        assertEquals(55, MercenaryMath.standingStep(50, MercenaryMath.MemberEvent.CALL_ANSWERED, 10), 0.001);
        assertEquals(40, MercenaryMath.standingStep(50, MercenaryMath.MemberEvent.CALL_MISSED, 10), 0.001);
        assertEquals(0, MercenaryMath.standingStep(80, MercenaryMath.MemberEvent.DESERTION, 10), 0.001);
        assertEquals(50, MercenaryMath.standingStep(50, MercenaryMath.MemberEvent.CAPTAIN_RELEASE, 10), 0.001,
                "a captain's release leaves clean — standing intact");
        assertTrue(MercenaryMath.dischargeDue(3, 3));
        assertFalse(MercenaryMath.dischargeDue(2, 3));
        assertEquals(50, MercenaryMath.startingStanding(0), 0.001);
        assertEquals(20, MercenaryMath.startingStanding(2), 0.001, "a breach record prices in — it never bars");
        assertTrue(MercenaryMath.memberWageShare(10, 100, MercenaryMath.Rank.SERGEANT)
                > MercenaryMath.memberWageShare(10, 0, MercenaryMath.Rank.RECRUIT));
    }

    @Test void successionIsOneListNoThumbOnTheScale() {
        var order = MercenaryMath.captainSuccessor(List.of(
                new MercenaryMath.Candidate("NPC:a", false, 60, 100, 3, 2, 5),
                new MercenaryMath.Candidate("PLAYER:b", true, 60, 120, 1, 1, 9),
                new MercenaryMath.Candidate("NPC:c", false, 90, 100, 9, 4, 2)));
        assertEquals(List.of("PLAYER:b", "NPC:c", "NPC:a"), order,
                "contribution first (the player earned it), then standing breaks the citizen tie");
    }

    @Test void viabilityDissolvesBelowFloorOrCaptainless() {
        assertTrue(MercenaryMath.bandViability(6, true, false, 3).viable());
        assertFalse(MercenaryMath.bandViability(2, true, true, 3).viable());
        assertFalse(MercenaryMath.bandViability(6, false, false, 3).viable());
        assertTrue(MercenaryMath.bandViability(6, false, true, 3).viable(), "a successor in the record keeps the band alive");
    }

    @Test void foundingDepositionTravelAndChronicle() {
        assertFalse(MercenaryMath.charterActivates(1, 2));
        assertTrue(MercenaryMath.charterActivates(2, 2));
        assertTrue(MercenaryMath.depositionPasses(2, 3));
        assertFalse(MercenaryMath.depositionPasses(1, 3), "majority of ALL officers — abstentions count against");
        assertEquals(0, MercenaryMath.travelDays(0, 500));
        assertEquals(2, MercenaryMath.travelDays(900, 500));
        assertTrue(MercenaryMath.chronicleWorthy(5000, 1000));
        assertFalse(MercenaryMath.chronicleWorthy(500, 1000));
        assertEquals(100, MercenaryMath.releaseFee(100, 2, tuning()), 0.001, "release fee = fraction (0.5) of remaining wages (100 x 2d)");
    }

    @Test void contractTypeParsingAcceptsSpecNames() {
        assertEquals(MercenaryMath.ContractType.GARRISON, MercenaryMath.ContractType.parse("garrison_defense"));
        assertEquals(MercenaryMath.ContractType.ESCORT, MercenaryMath.ContractType.parse("CARAVAN ESCORT"));
        assertEquals(MercenaryMath.ContractType.BODYGUARD, MercenaryMath.ContractType.parse("personal-bodyguard"));
        assertNull(MercenaryMath.ContractType.parse("assassination"), "no such contract exists — by construction");
    }
}
