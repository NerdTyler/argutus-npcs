package com.argutus.npcs.logic;

import com.argutus.npcs.store.IndustryData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §72 (1.5.34) contribution log + loyalty bonuses — the brief's
 * §72.11 pins: deposit-time valuation (live reference, snapshot
 * shadow via the §50 selection, unpriced books 0 AND logs),
 * high-water netting (re-deposit = 0), the 500/day cap, the
 * fail-closed chest classifier, the bonus math (flat 10%, pool
 * cap defer-all, runway suspension, floor), the eleven-row
 * government table incl. the Theocracy split, Collective pool
 * routing, Anarchist no-standing, companies never bonused, and
 * per-faction standing separation.
 */
class Section72Test {

    private static final String P = "player-1";

    /** Book one deposit the way the manager does: price → net → record. Returns the new ledger. */
    private static Map<String, Object> deposit(Map<String, Object> ledger, String mat, int count,
                                               double unitPrice, double cap, long day) {
        var net = ContributorMath.netOf(ledger, P, mat);
        double capLeft = ContributorMath.capRemaining(ledger, P, day, cap);
        var res = ContributorMath.depositCredit(net, count, unitPrice, capLeft);
        return ContributorMath.recordGoods(ledger, P, "Pat", mat, res.net(), res.creditedValue(), day);
    }

    // ------------------------------------------------------------ valuation (§72.4)

    @Test void depositTimeValueBooksAtFullMarketReference() {
        // 64 logs at a 0.734 reference book 46.98 — the FULL reference, not the 0.5 export rate.
        var res = ContributorMath.depositCredit(ContributorMath.NetState.ZERO, 64, 0.734, 500);
        assertEquals(46.98, res.creditedValue(), 1e-9);
        assertEquals(64, res.net().deposited());
        assertEquals(64, res.net().highwater());
    }

    @Test void snapshotShadowBooksWhenTheMarketIsDown() {
        // The §50 layer's selection: live price wins; the daily snapshot shadow books when live is absent.
        assertEquals(3.5, PriceMath.selectReference(3.5, 2.0), 1e-9);
        assertEquals(2.0, PriceMath.selectReference(null, 2.0), 1e-9);
        assertNull(PriceMath.selectReference(null, null));
        var res = ContributorMath.depositCredit(ContributorMath.NetState.ZERO, 10, 2.0, 500);
        assertEquals(20.0, res.creditedValue(), 1e-9); // shadow-priced goods book at the shadow reference
    }

    @Test void unpricedBooksZeroAndStillLogs() {
        var ledger = deposit(ContributorMath.emptyLedger(), "ODD_JUNK", 32, 0, 500, 3);
        assertEquals(0.0, ContributorMath.valueOf(ledger, P), 1e-9); // books 0 …
        var net = ContributorMath.netOf(ledger, P, "ODD_JUNK");
        assertEquals(32, net.deposited()); // … but the act is on the book: netting state exists
        assertTrue(ContributorMath.roll(ledger).isEmpty()); // a 0-value giver never reaches the roll
        // and no flat floor is invented: withdraw the junk and re-deposit the SAME 32 at a real
        // price — the highwater still nets it to exactly 0 (price arriving later buys nothing)
        var wd = ContributorMath.applyWithdrawal(net, 32);
        var res = ContributorMath.depositCredit(wd.net(), 32, 5.0, 500);
        assertEquals(0.0, res.creditedValue(), 1e-9);
    }

    @Test void canonicalNameMappingInheritedFromTheHook() {
        assertEquals("WHITE_WOOL", com.argutus.npcs.hook.MarketPriceHook.canonical("WOOL"));
        assertEquals("OAK_LOG", com.argutus.npcs.hook.MarketPriceHook.canonical("oak_log"));
    }

    // ------------------------------------------------------------ netting (§72.5)

    @Test void redepositOfTheSameGoodsBooksExactlyZero() {
        var ledger = deposit(ContributorMath.emptyLedger(), "OAK_LOG", 64, 1.0, 500, 1);
        assertEquals(64.0, ContributorMath.valueOf(ledger, P), 1e-9);
        // withdraw all 64: lifetime value NEVER un-books …
        var net = ContributorMath.netOf(ledger, P, "OAK_LOG");
        var wd = ContributorMath.applyWithdrawal(net, 64);
        assertTrue(wd.reclaimed());
        ledger = ContributorMath.recordWithdrawal(ledger, P, "OAK_LOG", wd.net());
        assertEquals(64.0, ContributorMath.valueOf(ledger, P), 1e-9);
        // … but re-depositing the same 64 books exactly 0
        var res = ContributorMath.depositCredit(ContributorMath.netOf(ledger, P, "OAK_LOG"), 64, 1.0, 500);
        assertEquals(0.0, res.creditedValue(), 1e-9);
        ledger = ContributorMath.recordGoods(ledger, P, "Pat", "OAK_LOG", res.net(), res.creditedValue(), 1);
        assertEquals(64.0, ContributorMath.valueOf(ledger, P), 1e-9);
        // genuinely new goods above the highwater book at the NEW price
        var res2 = ContributorMath.depositCredit(ContributorMath.netOf(ledger, P, "OAK_LOG"), 16, 2.0, 500);
        assertEquals(32.0, res2.creditedValue(), 1e-9);
    }

    @Test void partialWithdrawalRefillsBeforeItEarns() {
        var ledger = deposit(ContributorMath.emptyLedger(), "BREAD", 100, 1.0, 500, 1);
        var wd = ContributorMath.applyWithdrawal(ContributorMath.netOf(ledger, P, "BREAD"), 40);
        ledger = ContributorMath.recordWithdrawal(ledger, P, "BREAD", wd.net());
        // re-deposit 40: refill only → 0; one more unit crosses the highwater → books
        assertEquals(0.0, ContributorMath.depositCredit(ContributorMath.netOf(ledger, P, "BREAD"), 40, 1.0, 500).creditedValue(), 1e-9);
        var net2 = ContributorMath.depositCredit(ContributorMath.netOf(ledger, P, "BREAD"), 40, 1.0, 500).net();
        assertEquals(1.0, ContributorMath.depositCredit(net2, 1, 1.0, 500).creditedValue(), 1e-9);
    }

    @Test void withdrawalByStrangerCreatesNoEntry() {
        var ledger = ContributorMath.recordWithdrawal(ContributorMath.emptyLedger(), "ghost", "OAK_LOG",
                new ContributorMath.NetState(0, 5, 0));
        assertEquals(0.0, ContributorMath.valueOf(ledger, "ghost"), 1e-9);
        assertTrue(ContributorMath.roll(ledger).isEmpty());
    }

    // ------------------------------------------------------------ the daily cap (§72.5 backstop)

    @Test void dailyCapStopsAtExactly500AndCoinIsExempt() {
        var ledger = deposit(ContributorMath.emptyLedger(), "DIAMOND", 100, 10.0, 500, 7); // raw 1000 → capped
        assertEquals(500.0, ContributorMath.valueOf(ledger, P), 1e-9);
        assertEquals(500.0, ContributorMath.capUsedOn(ledger, P, 7), 1e-9);
        assertEquals(0.0, ContributorMath.capRemaining(ledger, P, 7, 500), 1e-9);
        // deposits past the cap still land (netting advances) but book 0 further credited value that day
        var res = ContributorMath.depositCredit(ContributorMath.netOf(ledger, P, "DIAMOND"), 10, 10.0,
                ContributorMath.capRemaining(ledger, P, 7, 500));
        assertEquals(0.0, res.creditedValue(), 1e-9);
        assertEquals(110, res.net().deposited());
        // the next day the cap resets
        assertEquals(500.0, ContributorMath.capRemaining(ledger, P, 8, 500), 1e-9);
        // coin gifts are exempt: recordCoin never touches the cap state
        var withCoin = ContributorMath.recordCoin(ledger, P, "Pat", 5000);
        assertEquals(5500.0, ContributorMath.valueOf(withCoin, P), 1e-9);
        assertEquals(500.0, ContributorMath.capUsedOn(withCoin, P, 7), 1e-9);
        assertEquals(5500.0, ContributorMath.unbonusedOf(withCoin, P), 1e-9);
    }

    // ------------------------------------------------------------ ladder + merged roll (§72.2, settled Q1)

    @Test void ladderBoundariesSharedWithSection71() {
        assertEquals("", ContributorMath.titleFor(249.99));
        assertEquals("Benefactor", ContributorMath.titleFor(250));
        assertEquals("Patron", ContributorMath.titleFor(1000));
        assertEquals("Pillar", ContributorMath.titleFor(2500));
        assertEquals("Founder", ContributorMath.titleFor(7500));
        assertEquals(CompanyDonorMath.titleFor(1234), ContributorMath.titleFor(1234)); // one vocabulary, delegated
    }

    @Test void mergedRollOrdersByValueThenSeniorityWithSpeciesVerbs() {
        var players = ContributorMath.recordCoin(ContributorMath.emptyLedger(), "p-a", "Ann", 300);
        players = ContributorMath.recordCoin(players, "p-b", "Bob", 900);
        var companies = CompanyDonorMath.recordGift(CompanyDonorMath.emptyLedger(), "co-a", "Alpha", 900, "Ann");
        companies = CompanyDonorMath.recordGift(companies, "co-b", "Beta", 100, "Bob");
        var lines = ContributorMath.mergedLines(players, companies);
        assertEquals(4, lines.size());
        // 900 tie: first-gift seniority breaks it — Alpha's company booked its first gift at
        // sequence 0, Bob at sequence 1, so Alpha leads the merged ordering.
        assertEquals("Benefactor Alpha — 900 given", lines.get(0));
        assertEquals("Benefactor Bob — 900 contributed", lines.get(1));
        assertEquals("Benefactor Ann — 300 contributed", lines.get(2));
        assertEquals("Beta — 100 given", lines.get(3));
    }

    @Test void perFactionStandingSeparation() {
        var argutus = ContributorMath.recordCoin(ContributorMath.emptyLedger(), P, "Pat", 7500);
        var other = ContributorMath.emptyLedger();
        assertEquals("Founder", ContributorMath.titleFor(ContributorMath.valueOf(argutus, P)));
        assertEquals(0.0, ContributorMath.valueOf(other, P), 1e-9); // gifts to Argutus say nothing about any other faction
        assertTrue(ContributorMath.rollLines(other).isEmpty());
    }

    // ------------------------------------------------------------ the chest classifier (§72.3, fail-closed)

    @Test void classifierTable() {
        assertEquals(ContributionChestMath.Flow.DEPOSIT_CURSOR, ContributionChestMath.classify("PLACE_ALL", true));
        assertEquals(ContributionChestMath.Flow.DEPOSIT_CURSOR, ContributionChestMath.classify("PLACE_ONE", true));
        assertEquals(ContributionChestMath.Flow.DEPOSIT_CURSOR, ContributionChestMath.classify("PLACE_SOME", true));
        assertEquals(ContributionChestMath.Flow.NONE, ContributionChestMath.classify("PLACE_ALL", false));
        assertEquals(ContributionChestMath.Flow.DEPOSIT_SHIFT, ContributionChestMath.classify("MOVE_TO_OTHER_INVENTORY", false));
        assertEquals(ContributionChestMath.Flow.WITHDRAWAL, ContributionChestMath.classify("MOVE_TO_OTHER_INVENTORY", true));
        assertEquals(ContributionChestMath.Flow.SWAP, ContributionChestMath.classify("SWAP_WITH_CURSOR", true));
        assertEquals(ContributionChestMath.Flow.HOTBAR_SWAP, ContributionChestMath.classify("HOTBAR_SWAP", true));
        assertEquals(ContributionChestMath.Flow.WITHDRAWAL, ContributionChestMath.classify("COLLECT_TO_CURSOR", true));
        assertEquals(ContributionChestMath.Flow.WITHDRAWAL, ContributionChestMath.classify("PICKUP_ALL", true));
        // fail-closed: anything unnamed credits nothing
        assertEquals(ContributionChestMath.Flow.NONE, ContributionChestMath.classify("UNKNOWN", true));
        assertEquals(ContributionChestMath.Flow.NONE, ContributionChestMath.classify("CLONE_STACK", true));
        assertEquals(ContributionChestMath.Flow.NONE, ContributionChestMath.classify(null, true));
    }

    @Test void shiftClickLandsOnlyWhatFits() {
        List<ContributionChestMath.Stack> full = new ArrayList<>();
        for (int i = 0; i < 27; i++) full.add(new ContributionChestMath.Stack("OAK_LOG", 64, 64));
        assertEquals(0, ContributionChestMath.shiftLanded(full, "OAK_LOG", 64, 64)); // a full chest credits 0
        List<ContributionChestMath.Stack> room = new ArrayList<>(full);
        room.set(0, new ContributionChestMath.Stack("OAK_LOG", 60, 64)); // 4 space in a matching stack
        room.set(1, null); // + one empty slot (64)
        assertEquals(68, ContributionChestMath.shiftLanded(room, "OAK_LOG", 64, 100));
        assertEquals(10, ContributionChestMath.shiftLanded(room, "OAK_LOG", 64, 10)); // bounded by the offer
        assertEquals(10, ContributionChestMath.shiftLanded(room, "BREAD", 64, 10)); // wrong material: only the one empty slot counts
        assertEquals(64, ContributionChestMath.shiftLanded(room, "BREAD", 64, 64));
    }

    @Test void cursorAndDragAmountsAreExact() {
        assertEquals(64, ContributionChestMath.cursorPlaced("PLACE_ALL", 64, 0, 64));
        assertEquals(1, ContributionChestMath.cursorPlaced("PLACE_ONE", 64, 0, 64));
        assertEquals(4, ContributionChestMath.cursorPlaced("PLACE_SOME", 64, 60, 64));
        assertEquals(32, ContributionChestMath.pickupTaken("PICKUP_HALF", 63));
        assertEquals(5, ContributionChestMath.dragDelta(10, 15));
        assertEquals(-3, ContributionChestMath.dragDelta(10, 7));
        assertEquals(0, ContributionChestMath.dragDelta(10, 10));
    }

    // ------------------------------------------------------------ the bonus engine (§72.6–§72.8)

    @Test void bonusIsFlatTenPercentAtTheWeeklyGateOnly() {
        var p = LoyaltyBonusMath.defaultPolicy("republic");
        assertTrue(LoyaltyBonusMath.bonusWeek(0));
        assertTrue(LoyaltyBonusMath.bonusWeek(7));
        assertFalse(LoyaltyBonusMath.bonusWeek(6));
        assertFalse(LoyaltyBonusMath.bonusWeek(-7));
        assertEquals(100.0, LoyaltyBonusMath.bonusFor(1000, p, false), 1e-9);
        assertEquals(5.0, LoyaltyBonusMath.bonusFor(50, p, false), 1e-9); // the dust minimum pays at exactly 50
        assertEquals(0.0, LoyaltyBonusMath.bonusFor(49.99, p, false), 1e-9);
    }

    @Test void poolCapDefersAllAndRunwaySuspends() {
        assertEquals(200.0, LoyaltyBonusMath.poolCap(2500, 500, 10), 1e-9); // 10% of headroom
        assertEquals(0.0, LoyaltyBonusMath.poolCap(400, 500, 10), 1e-9); // below the floor: no pool
        assertTrue(LoyaltyBonusMath.paysWhole(200, 200));
        assertFalse(LoyaltyBonusMath.paysWhole(200.01, 200)); // over the pool: ALL defer, no dribble
        assertFalse(LoyaltyBonusMath.paysWhole(0, 200));
        assertTrue(LoyaltyBonusMath.suspended(29, 30)); // §65.5: under 30 days the beat never runs
        assertFalse(LoyaltyBonusMath.suspended(30, 30));
        assertFalse(LoyaltyBonusMath.suspended(0, 0)); // a 0 threshold disables the gate
        assertTrue(LoyaltyBonusMath.breachesFloor(2500, 2000, 500));
        assertFalse(LoyaltyBonusMath.breachesFloor(2500, 1999, 500));
    }

    @Test void accumulatorZeroesOnlyOnSuccessfulPaymentShape() {
        var ledger = ContributorMath.recordCoin(ContributorMath.emptyLedger(), P, "Pat", 1000);
        assertEquals(1000.0, ContributorMath.unbonusedOf(ledger, P), 1e-9);
        var paid = ContributorMath.clearUnbonused(ledger, P);
        assertEquals(0.0, ContributorMath.unbonusedOf(paid, P), 1e-9);
        assertEquals(1000.0, ContributorMath.valueOf(paid, P), 1e-9); // lifetime standing never decreases
        assertEquals(1000.0, ContributorMath.unbonusedOf(ledger, P), 1e-9); // input never mutated — a failed payment keeps the debt of gratitude
    }

    // ------------------------------------------------------------ the POOL settlement (§72.6, audit fix L1)

    @Test void collectivePoolBonusIsPaidFromTheTreasury() {
        // Two contributors thanked in one Collective beat: 1000 + 500 unbonused at the flat 10%.
        var ledger = ContributorMath.recordCoin(ContributorMath.emptyLedger(), P, "Pat", 1000);
        ledger = ContributorMath.recordCoin(ledger, "player-2", "Pip", 500);
        var collective = LoyaltyBonusMath.defaultPolicy("collective");
        double totalDue = LoyaltyBonusMath.bonusFor(1000, collective, false)
                + LoyaltyBonusMath.bonusFor(500, collective, false);
        assertEquals(150.0, totalDue, 1e-9);
        // The manager's sequence (NpcManager.loyaltyBonusDaily POOL branch), gated on the
        // settlement verdict: withdraw the whole total from the treasury FIRST; only on
        // success credit the capital's §52 pool and zero each unbonused accumulator.
        List<Map<String, Object>> pools = new ArrayList<>();
        var pool = IndustryData.poolEntry(pools, "cap-town", "f1", true);
        var s = LoyaltyBonusMath.settlePool(2500, IndustryData.poolBalance(pool), totalDue, true);
        assertTrue(s.paid());
        assertEquals(2350.0, s.treasuryAfter(), 1e-9); // the treasury is debited EXACTLY the credited amount
        assertEquals(150.0, s.poolAfter(), 1e-9);
        if (s.paid()) {
            IndustryData.poolCredit(pool, totalDue);
            ledger = ContributorMath.clearUnbonused(ledger, P);
            ledger = ContributorMath.clearUnbonused(ledger, "player-2");
        }
        assertEquals(150.0, IndustryData.poolBalance(pool), 1e-9); // treasury → pool, the full total
        assertEquals(0.0, ContributorMath.unbonusedOf(ledger, P), 1e-9); // zeroed only on success
        assertEquals(0.0, ContributorMath.unbonusedOf(ledger, "player-2"), 1e-9);
        assertEquals(1500.0, ContributorMath.valueOf(ledger, P) + ContributorMath.valueOf(ledger, "player-2"), 1e-9,
                "lifetime standing never moves — only the unbonused debt is thanked off");
    }

    @Test void collectivePoolBonusWithFailedWithdrawMovesNothing() {
        var ledger = ContributorMath.recordCoin(ContributorMath.emptyLedger(), P, "Pat", 1000);
        List<Map<String, Object>> pools = new ArrayList<>();
        var pool = IndustryData.poolEntry(pools, "cap-town", "f1", true);
        IndustryData.poolCredit(pool, 40); // a balance an earlier week left in the pool
        // Insufficient treasury (the withdraw fails): the settlement does not pay, so the
        // manager credits nothing and zeroes nothing — the beat retries whole next week.
        // (Before the audit fix this branch credited the pool with NO debit at all: minted money.)
        var s = LoyaltyBonusMath.settlePool(120, IndustryData.poolBalance(pool), 100.0, false);
        assertFalse(s.paid());
        assertEquals(120.0, s.treasuryAfter(), 1e-9);
        assertEquals(40.0, s.poolAfter(), 1e-9);
        if (s.paid()) { // unreachable on a failed withdraw — the unchanged state below pins that
            IndustryData.poolCredit(pool, 100.0);
            ledger = ContributorMath.clearUnbonused(ledger, P);
        }
        assertEquals(40.0, IndustryData.poolBalance(pool), 1e-9); // pool unchanged
        assertEquals(1000.0, ContributorMath.unbonusedOf(ledger, P), 1e-9); // accumulator unchanged, nothing paid
    }

    // ------------------------------------------------------------ the eleven-row table (§72.7)

    @Test void governmentTableVerbatim() {
        // gov → (rate, eligibility, destination, adherentSplit)
        Object[][] rows = {
                {"republic", 10.0, "EVERYONE", "COIN", false},
                {"fascist", 10.0, "MEMBERS_ONLY", "COIN", false},
                {"monarchy", 10.0, "EVERYONE", "COIN", false},
                {"theocracy", 10.0, "EVERYONE", "COIN", true},
                {"collective", 10.0, "EVERYONE", "POOL", false},
                {"oligarchy", 10.0, "EVERYONE", "COIN", false},
                {"anarchist", 0.0, "NONE", "NONE", false},
                {"warband", 10.0, "EVERYONE", "COIN", false},
                {"junta", 10.0, "MEMBERS_ONLY", "COIN", false},
                {"feudal", 10.0, "EVERYONE", "COIN", false},
                {"technocracy", 10.0, "EVERYONE", "COIN", false},
        };
        for (Object[] r : rows) {
            var p = LoyaltyBonusMath.defaultPolicy((String) r[0]);
            assertEquals((double) r[1], p.ratePct(), 1e-9, (String) r[0]);
            assertEquals(r[2], p.eligibility().name(), (String) r[0]);
            assertEquals(r[3], p.destination().name(), (String) r[0]);
            assertEquals(r[4], p.adherentSplit(), (String) r[0]);
        }
        // unknown governments read the open fallback row
        var fb = LoyaltyBonusMath.defaultPolicy("martian");
        assertEquals(10.0, fb.ratePct(), 1e-9);
        assertEquals(LoyaltyBonusMath.Destination.COIN, fb.destination());
    }

    @Test void theocracySplitsTenFiveOnAdherence() {
        var p = LoyaltyBonusMath.defaultPolicy("theocracy");
        assertEquals(100.0, LoyaltyBonusMath.bonusFor(1000, p, true), 1e-9);  // state-faith adherent: 10%
        assertEquals(50.0, LoyaltyBonusMath.bonusFor(1000, p, false), 1e-9);  // everyone else: 5%
        assertEquals(5.0, LoyaltyBonusMath.effectiveRatePct(p, false), 1e-9);
    }

    @Test void fascistAndJuntaRefuseForeignersAndPayMembers() {
        for (String gov : List.of("fascist", "junta")) {
            var p = LoyaltyBonusMath.defaultPolicy(gov);
            assertFalse(LoyaltyBonusMath.eligible(p, false), gov); // a foreigner's gift books but is never bonused
            assertTrue(LoyaltyBonusMath.eligible(p, true), gov);
        }
        for (String gov : List.of("republic", "monarchy", "warband", "feudal", "technocracy", "oligarchy", "collective"))
            assertTrue(LoyaltyBonusMath.eligible(LoyaltyBonusMath.defaultPolicy(gov), false), gov);
    }

    @Test void collectivePaysThePoolAndAnarchistKeepsNoStanding() {
        var collective = LoyaltyBonusMath.defaultPolicy("collective");
        assertEquals(LoyaltyBonusMath.Destination.POOL, collective.destination()); // the pool, never a purse
        assertTrue(LoyaltyBonusMath.keepsStanding(collective));
        var anarchist = LoyaltyBonusMath.defaultPolicy("anarchist");
        assertFalse(LoyaltyBonusMath.keepsStanding(anarchist)); // no record, no beat
        assertFalse(LoyaltyBonusMath.eligible(anarchist, true));
        assertEquals(0.0, LoyaltyBonusMath.bonusFor(100000, anarchist, true), 1e-9);
    }

    @Test void companiesNeverAppearInTheBonusPopulation() {
        // §71's wall: the bonus engine's population is the contributors ledger ONLY.
        // A faction holding both books: the company ledger contributes no Standing,
        // no unbonused accumulator, nothing for the beat to read.
        var contributors = ContributorMath.recordCoin(ContributorMath.emptyLedger(), P, "Pat", 600);
        var companies = CompanyDonorMath.recordGift(CompanyDonorMath.emptyLedger(), "co-a", "Alpha", 100000, "Ann");
        var roll = ContributorMath.roll(contributors);
        assertEquals(1, roll.size());
        assertEquals(600.0, roll.get(0).unbonused(), 1e-9); // only the player's 600 is bonused-eligible value
        assertEquals(60.0, LoyaltyBonusMath.bonusFor(roll.get(0).unbonused(),
                LoyaltyBonusMath.defaultPolicy("republic"), false), 1e-9);
        // the company's 100,000 lives only on the merged READING (honour), never in a payment
        assertEquals(2, ContributorMath.mergedRoll(contributors, companies).size());
    }
}
