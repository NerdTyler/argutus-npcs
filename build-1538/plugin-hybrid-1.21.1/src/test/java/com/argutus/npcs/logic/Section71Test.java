package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §71 (1.5.34) company donations — the brief's §71.10 pins:
 * DonationPolicyMath's eleven-government table verbatim, the
 * uniform gift definition, assessment math (floor/cap/cadence),
 * the soft teeth (arrears + seizure-risk, NO board exclusion),
 * and CompanyDonorMath's coin ladder + roll.
 */
class Section71Test {

    // ------------------------------------------------------------ the gift definition (§71.2, uniform)

    @Test void threeFormsCountRawGoodsDoNot() {
        assertTrue(DonationPolicyMath.countsAsGift("COIN", 100));
        assertTrue(DonationPolicyMath.countsAsGift("WRITE_OFF", 0.01));
        assertTrue(DonationPolicyMath.countsAsGift("WAIVER", 150));
        assertTrue(DonationPolicyMath.countsAsGift("coin", 5)); // case-insensitive
        assertFalse(DonationPolicyMath.countsAsGift("GOODS", 500)); // raw goods into a chest: named exclusion
        assertFalse(DonationPolicyMath.countsAsGift("CHEST", 500));
        assertFalse(DonationPolicyMath.countsAsGift(null, 500));
        assertFalse(DonationPolicyMath.countsAsGift("COIN", 0));
        assertFalse(DonationPolicyMath.countsAsGift("COIN", -5));
    }

    @Test void writeOffValueIsOwedMinusPaid() {
        assertEquals(750.0, DonationPolicyMath.writeOffValue(1000, 250), 1e-9);
        assertEquals(0.0, DonationPolicyMath.writeOffValue(1000, 1000), 1e-9);
        assertEquals(0.0, DonationPolicyMath.writeOffValue(1000, 1250), 1e-9);
    }

    @Test void companiesFormStringsMatch() {
        // Companies 1.3.14 DonationMath.FORM_* values, accepted exactly.
        assertEquals("COIN", DonationPolicyMath.FORM_COIN);
        assertEquals("WRITE_OFF", DonationPolicyMath.FORM_WRITE_OFF);
        assertEquals("WAIVER", DonationPolicyMath.FORM_WAIVER);
    }

    // ------------------------------------------------------------ the ladder (§71.5, settled Q1/Q3)

    @Test void ladderBoundaries() {
        assertEquals("", CompanyDonorMath.titleFor(0));
        assertEquals("", CompanyDonorMath.titleFor(249.99));
        assertEquals("Benefactor", CompanyDonorMath.titleFor(250));
        assertEquals("Benefactor", CompanyDonorMath.titleFor(999));
        assertEquals("Patron", CompanyDonorMath.titleFor(1000));
        assertEquals("Patron", CompanyDonorMath.titleFor(2499));
        assertEquals("Pillar", CompanyDonorMath.titleFor(2500));
        assertEquals("Pillar", CompanyDonorMath.titleFor(7499));
        assertEquals("Founder", CompanyDonorMath.titleFor(7500));
        assertEquals("Founder", CompanyDonorMath.titleFor(100000));
    }

    @Test void ledgerAccumulatesAndRollOrders() {
        var ledger = CompanyDonorMath.emptyLedger();
        ledger = CompanyDonorMath.recordGift(ledger, "co-a", "Alpha", 100, "Ann");
        ledger = CompanyDonorMath.recordGift(ledger, "co-b", "Beta", 300, "Bob");
        ledger = CompanyDonorMath.recordGift(ledger, "co-a", "Alpha II", 200, "Ann");
        assertEquals(300.0, CompanyDonorMath.totalOf(ledger, "co-a"), 1e-9);
        assertEquals(300.0, CompanyDonorMath.totalOf(ledger, "co-b"), 1e-9);
        var roll = CompanyDonorMath.roll(ledger);
        assertEquals(2, roll.size());
        assertEquals("co-a", roll.get(0).company()); // tie on total: first-gift seniority wins
        assertEquals("Alpha II", roll.get(0).companyName()); // name refreshes at latest gift
        assertEquals(2, roll.get(0).gifts());
        assertEquals("Benefactor Alpha II — 300 given", CompanyDonorMath.rollLines(ledger).get(0));
        // non-positive gifts record nothing
        var same = CompanyDonorMath.recordGift(ledger, "co-c", "Gamma", 0, "Gus");
        assertEquals(0.0, CompanyDonorMath.totalOf(same, "co-c"), 1e-9);
        // input never mutated
        assertEquals(0.0, CompanyDonorMath.totalOf(CompanyDonorMath.emptyLedger(), "co-a"), 1e-9);
    }

    @Test void perFactionIsolation() {
        var a = CompanyDonorMath.recordGift(CompanyDonorMath.emptyLedger(), "co-a", "Alpha", 7500, "Ann");
        var b = CompanyDonorMath.emptyLedger();
        assertEquals("Founder", CompanyDonorMath.titleFor(CompanyDonorMath.totalOf(a, "co-a")));
        assertEquals(0.0, CompanyDonorMath.totalOf(b, "co-a"), 1e-9);
        assertTrue(CompanyDonorMath.rollLines(b).isEmpty());
    }

    // ------------------------------------------------------------ the eleven-government table (§71.4)

    private DonationPolicyMath.Policy pol(String gov) { return DonationPolicyMath.defaultPolicy(gov); }

    @Test void fascistRow() {
        var p = pol("fascist");
        assertEquals(DonationPolicyMath.Posture.COMPELLED, p.posture());
        assertEquals(5, p.assessPct()); assertEquals(500, p.floor()); assertEquals(10, p.capPct());
        assertEquals(DonationPolicyMath.Landing.TREASURY, p.landing());
        assertEquals(DonationPolicyMath.Credit.STATE_ABSORBED, p.credit());
        assertFalse(p.autoDebit()); // issued, never taken
    }

    @Test void collectiveRow() {
        var p = pol("collective");
        assertEquals(DonationPolicyMath.Posture.COMPELLED, p.posture());
        assertEquals(250, p.floor());
        assertEquals(DonationPolicyMath.Landing.POOL, p.landing());
        assertEquals(DonationPolicyMath.Credit.COLLECTIVE, p.credit());
        assertTrue(p.autoDebit());
    }

    @Test void juntaRow() {
        var p = pol("junta");
        assertEquals(DonationPolicyMath.Posture.EXPECTED, p.posture());
        assertEquals(5, p.assessPct());
        assertEquals(DonationPolicyMath.Landing.TREASURY, p.landing());
        assertEquals(DonationPolicyMath.Credit.COUNCIL_BOOK, p.credit());
        assertFalse(p.autoDebit());
    }

    @Test void monarchyRow() {
        var p = pol("monarchy");
        assertEquals(DonationPolicyMath.Posture.ENCOURAGED, p.posture());
        assertEquals(0, p.assessPct());
        assertEquals(DonationPolicyMath.Credit.PERSONAL, p.credit());
        assertEquals(DonationPolicyMath.Landing.TREASURY, p.landing());
    }

    @Test void theocracyRow() {
        var p = pol("theocracy");
        assertEquals(DonationPolicyMath.Posture.EXPECTED, p.posture());
        assertEquals(2, p.assessPct());
        assertTrue(p.faithTithe());
        assertEquals(DonationPolicyMath.Credit.TEMPLE, p.credit());
        assertEquals(DonationPolicyMath.Landing.TREASURY, p.landing());
    }

    @Test void republicRow() {
        var p = pol("republic");
        assertEquals(DonationPolicyMath.Posture.VOLUNTARY, p.posture());
        assertEquals(0, p.assessPct());
        assertEquals(DonationPolicyMath.Credit.PUBLIC, p.credit());
    }

    @Test void oligarchyRow() {
        var p = pol("oligarchy");
        assertEquals(DonationPolicyMath.Posture.VOLUNTARY, p.posture());
        assertEquals(DonationPolicyMath.Credit.RANKED, p.credit());
        assertEquals(DonationPolicyMath.Landing.TREASURY, p.landing());
    }

    @Test void feudalRow() {
        var p = pol("feudal");
        assertEquals(DonationPolicyMath.Posture.EXPECTED, p.posture());
        assertEquals(0, p.assessPct()); // custom, not arithmetic — no % assessment
        assertEquals(DonationPolicyMath.Credit.LOYALTY, p.credit());
    }

    @Test void technocracyRow() {
        var p = pol("technocracy");
        assertEquals(DonationPolicyMath.Posture.EXPECTED, p.posture());
        assertEquals(3, p.assessPct());
        assertTrue(p.autoDebit());
        assertEquals(DonationPolicyMath.Credit.DATA, p.credit());
    }

    @Test void warbandRow() {
        var p = pol("warband");
        assertEquals(DonationPolicyMath.Posture.VOLUNTARY, p.posture());
        assertEquals(DonationPolicyMath.Credit.ANNOUNCED, p.credit());
    }

    @Test void anarchistRow() {
        var p = pol("anarchist");
        assertEquals(DonationPolicyMath.Posture.VOLUNTARY, p.posture());
        assertEquals(DonationPolicyMath.Landing.POOL, p.landing());
        assertEquals(DonationPolicyMath.Credit.NONE, p.credit()); // no roll, no titles
    }

    @Test void unknownAndCaseFallback() {
        assertEquals(DonationPolicyMath.Posture.COMPELLED, DonationPolicyMath.defaultPolicy("Fascist").posture());
        assertEquals(DonationPolicyMath.Posture.COMPELLED, DonationPolicyMath.defaultPolicy("FASCIST").posture());
        assertEquals(DonationPolicyMath.FALLBACK, DonationPolicyMath.defaultPolicy("atlantis"));
        assertEquals(DonationPolicyMath.FALLBACK, DonationPolicyMath.defaultPolicy(null));
        assertEquals(DonationPolicyMath.Posture.VOLUNTARY, DonationPolicyMath.FALLBACK.posture());
        assertEquals(DonationPolicyMath.Landing.TREASURY, DonationPolicyMath.FALLBACK.landing());
    }

    // ------------------------------------------------------------ assessment math

    @Test void floorExemptionAtExactly500() {
        var fascist = pol("fascist");
        assertEquals(0, DonationPolicyMath.assessmentAmount(500, fascist, true), 1e-9);
        assertEquals(0, DonationPolicyMath.assessmentAmount(499, fascist, true), 1e-9);
        assertEquals(0.05, DonationPolicyMath.assessmentAmount(501, fascist, true), 1e-9);
    }

    @Test void pctOfAboveFloorOnly() {
        // fascist 5% on 2,500 treasury: 5% of (2500-500) = 100 (≈14/day, claim-upkeep scale, §71.8)
        assertEquals(100, DonationPolicyMath.assessmentAmount(2500, pol("fascist"), true), 1e-9);
        assertEquals(100, DonationPolicyMath.assessmentAmount(2500, pol("junta"), true), 1e-9);
        // technocracy 3%: 3% of 2000 = 60
        assertEquals(60, DonationPolicyMath.assessmentAmount(2500, pol("technocracy"), true), 1e-9);
        // theocracy tithe 2%: 2% of 2000 = 40, adherents only
        assertEquals(40, DonationPolicyMath.assessmentAmount(2500, pol("theocracy"), true), 1e-9);
        assertEquals(0, DonationPolicyMath.assessmentAmount(2500, pol("theocracy"), false), 1e-9);
    }

    @Test void capAtTenPercent() {
        // a steep configured row still cannot exceed 10% of treasury
        var steep = new DonationPolicyMath.Policy(DonationPolicyMath.Posture.COMPELLED, 90, 500, 10,
                DonationPolicyMath.Landing.TREASURY, DonationPolicyMath.Credit.PUBLIC, false, false);
        assertEquals(100, DonationPolicyMath.assessmentAmount(1000, steep, true), 1e-9);
    }

    @Test void collectiveSweepIsWholeSurplusAbove250() {
        assertEquals(750, DonationPolicyMath.assessmentAmount(1000, pol("collective"), true), 1e-9);
        assertEquals(0, DonationPolicyMath.assessmentAmount(250, pol("collective"), true), 1e-9);
        assertEquals(0, DonationPolicyMath.assessmentAmount(200, pol("collective"), true), 1e-9);
    }

    @Test void voluntaryAndCustomRowsAssessNothing() {
        for (String gov : List.of("republic", "oligarchy", "warband", "anarchist", "monarchy", "feudal"))
            assertEquals(0, DonationPolicyMath.assessmentAmount(100000, pol(gov), true), 1e-9, gov);
    }

    @Test void cadenceIsWeekly() {
        assertTrue(DonationPolicyMath.assessmentWeek(0));
        assertTrue(DonationPolicyMath.assessmentWeek(7));
        assertTrue(DonationPolicyMath.assessmentWeek(70));
        assertFalse(DonationPolicyMath.assessmentWeek(1));
        assertFalse(DonationPolicyMath.assessmentWeek(6));
        assertFalse(DonationPolicyMath.assessmentWeek(-7));
    }

    // ------------------------------------------------------------ soft teeth (settled Q2)

    @Test void teethAreSoftNoBoardExclusion() {
        assertFalse(DonationPolicyMath.boardExclusion()); // pinned: arrears never exclude from the contract board
        assertEquals(5, DonationPolicyMath.SEIZURE_RISK_PER_MISS);
        assertTrue(DonationPolicyMath.rollShame("fascist"));
        assertTrue(DonationPolicyMath.rollShame("JUNTA"));
        assertFalse(DonationPolicyMath.rollShame("republic"));
        assertFalse(DonationPolicyMath.rollShame("monarchy"));
    }

    @Test void autoDebitOnlyCollectiveTechnocracy() {
        assertTrue(DonationPolicyMath.autoDebitAllowed("collective"));
        assertTrue(DonationPolicyMath.autoDebitAllowed("Technocracy"));
        for (String gov : List.of("fascist", "junta", "theocracy", "feudal", "republic", "monarchy", "oligarchy", "warband", "anarchist"))
            assertFalse(DonationPolicyMath.autoDebitAllowed(gov), gov);
    }

    @Test void arrearsBookkeeping() {
        var arrears = new java.util.ArrayList<>(List.of(
                DonationPolicyMath.arrearsEntry("co-a", 100, 7),
                DonationPolicyMath.arrearsEntry("co-a", 50, 14),
                DonationPolicyMath.arrearsEntry("co-b", 25, 7)));
        assertEquals(150, DonationPolicyMath.arrearsTotal(arrears, "co-a"), 1e-9);
        assertEquals(25, DonationPolicyMath.arrearsTotal(arrears, "co-b"), 1e-9);
        assertEquals(0, DonationPolicyMath.arrearsTotal(arrears, "co-c"), 1e-9);
        assertTrue(DonationPolicyMath.arrearsBookedOn(arrears, "co-a", 7)); // once per missed week
        assertFalse(DonationPolicyMath.arrearsBookedOn(arrears, "co-a", 21));
        assertEquals("co-a", DonationPolicyMath.arrearsCompany(arrears.get(0)));
        assertEquals(100, DonationPolicyMath.arrearsAmount(arrears.get(0)), 1e-9);
        assertEquals(7, DonationPolicyMath.arrearsDay(arrears.get(0)));
    }

    @Test void rollLineUsesGivenNeverInvested() {
        var ledger = CompanyDonorMath.recordGift(CompanyDonorMath.emptyLedger(), "co-a", "Alpha", 1000, "Ann");
        String line = CompanyDonorMath.rollLines(ledger).get(0);
        assertEquals("Patron Alpha — 1000 given", line);
        assertFalse(line.toLowerCase().contains("invest"));
    }

    @Test void dissolvedMarkerIsDisplayOnly() {
        // the ledger itself carries no dissolved flag: the marker is a surface
        // decision (manager checks Companies liveness), the record persists whole.
        var ledger = CompanyDonorMath.recordGift(CompanyDonorMath.emptyLedger(), "co-a", "Alpha", 250, "Ann");
        @SuppressWarnings("unchecked")
        var entry = (Map<String, Object>) ledger.get("co-a");
        assertFalse(entry.containsKey("dissolved"));
        assertEquals(250.0, CompanyDonorMath.totalOf(ledger, "co-a"), 1e-9);
    }
}
