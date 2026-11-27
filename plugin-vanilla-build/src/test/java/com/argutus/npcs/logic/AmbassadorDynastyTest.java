package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.argutus.npcs.logic.DynastyMath.Candidate;
/** Ambassador pairing/immunity + dynasty line computation (Tyler 2026-11-27). */
class AmbassadorDynastyTest {
    @Test void pairingRule() {
        assertEquals(0.0, AmbassadorMath.channelStrength(false, true, true), 0.001);   // empty office
        assertEquals(0.5, AmbassadorMath.channelStrength(true, false, false), 0.001);  // envoy-at-large
        assertEquals(0.5, AmbassadorMath.channelStrength(true, true, false), 0.001);   // posted but not resident
        assertEquals(1.0, AmbassadorMath.channelStrength(true, true, true), 0.001);    // the instrument, whole
        assertFalse(AmbassadorMath.earlyWarning(true, false, false));
        assertTrue(AmbassadorMath.earlyWarning(true, true, true));
        assertEquals(0.5, AmbassadorMath.marriageChannel(true, false, false), 0.001);  // marriage = first embassy
        assertEquals(1.0, AmbassadorMath.marriageChannel(true, true, true), 0.001);
        assertEquals(0.0, AmbassadorMath.marriageChannel(false, true, true), 0.001);   // same-faction: no pair channel
    }
    @Test void immunityInvariants() {
        assertFalse(AmbassadorMath.canBeJailed(true));
        assertFalse(AmbassadorMath.canBeCaptured(true));
        assertFalse(AmbassadorMath.canBeSentenced(true));
        assertTrue(AmbassadorMath.canBeJailed(false));
        assertTrue(AmbassadorMath.evacuatesOnWar(true));
        assertFalse(AmbassadorMath.embassyLootable());
        assertTrue(AmbassadorMath.postingAllowed(0, 1));
        assertFalse(AmbassadorMath.postingAllowed(1, 1));
        assertTrue(AmbassadorMath.postingsWithinLimit(1, false, 1, 4));
        assertFalse(AmbassadorMath.postingsWithinLimit(3, false, 1, 4));
        assertTrue(AmbassadorMath.postingsWithinLimit(3, true, 1, 4));
    }
    private List<Candidate> family() {
        return List.of(
            new Candidate("kin-eldest", true, 0, 0, true, 0.1, 30),
            new Candidate("kin-second", true, 1, 2, false, 0.1, 80),
            new Candidate("officer", false, 0, 5, true, 0.1, 60),
            new Candidate("rich", false, 0, 0, false, 0.9, 10));
    }
    @Test void linePerGovernmentSameFamilyDifferentOrders() {
        var fam = family();
        var monarchy = DynastyMath.lineOrder("monarchy", fam, null);
        assertEquals("kin-eldest", monarchy.get(0));            // primogeniture
        assertEquals("kin-second", monarchy.get(1));
        var oligarchy = DynastyMath.lineOrder("oligarchy", fam, null);
        assertEquals("rich", oligarchy.get(0));                 // shares decide
        var junta = DynastyMath.lineOrder("junta", fam, null);
        assertEquals("officer", junta.get(0));                  // barracks outranks bloodline
        assertEquals("kin-second", junta.get(1));               // ranked kin ahead of unranked kin
        var theocracy = DynastyMath.lineOrder("theocracy", fam, null);
        assertEquals("kin-eldest", theocracy.get(0));           // faithful kin: founder's line carries sanctity
        var fascist = DynastyMath.lineOrder("fascist", fam, "officer");
        assertEquals("officer", fascist.get(0));                // designation beats the default line
        var fascistDefault = DynastyMath.lineOrder("fascist", fam, null);
        assertEquals("kin-eldest", fascistDefault.get(0));      // absent designation: kin are the line
    }
    @Test void kinBonusSingleSourceAndNoDoubleCount() {
        assertEquals(0.15, DynastyMath.kinBonus(0.15), 0.001);
        // no dilution: the bonus at generation 7 equals generation 0 (fixed law)
        assertTrue(DynastyMath.hereditary("monarchy"));
        assertTrue(DynastyMath.hereditary("oligarchy"));
        assertFalse(DynastyMath.hereditary("republic"));
        var kin = new Candidate("k", true, 0, 0, false, 0, 0);
        assertEquals(0.0, DynastyMath.standingScore("monarchy", kin, 0.15), 0.001); // hereditary: position only, no number
        assertTrue(DynastyMath.standingScore("republic", kin, 0.15) > 0);           // republic: recognition bonus only
        assertTrue(DynastyMath.challengeRightful("warband", true));
        assertFalse(DynastyMath.challengeRightful("warband", false));
    }
    @Test void spouseCapMatrix() {
        // Q4 SETTLED grid: faith doctrine x civil ceiling
        assertEquals(1, MarriageMath.spouseCap(false, 4, "theocracy"));
        assertEquals(4, MarriageMath.spouseCap(true, 4, "theocracy"));   // faith governs entirely
        assertEquals(1, MarriageMath.spouseCap(true, 4, "republic"));    // civil registration cap 1
        assertEquals(1, MarriageMath.spouseCap(true, 4, "collective"));
        assertEquals(4, MarriageMath.spouseCap(true, 4, "monarchy"));    // dynastic: faith allows
        assertEquals(4, MarriageMath.spouseCap(true, 4, "fascist"));
        assertEquals(4, MarriageMath.spouseCap(true, 4, "warband"));     // civil silent: faith decides
        assertEquals(1, MarriageMath.spouseCap(false, 4, "warband"));    // faithless/monogamous faith = 1
        assertTrue(MarriageMath.capLine(true, 4, "republic", 1).contains("Your cap: 1"));
    }
    @Test void heirTierStrongerThanKin() {
        assertEquals(0.25, DynastyMath.effectiveBonus(true, 0.15, 0.25), 0.001);
        assertEquals(0.15, DynastyMath.effectiveBonus(false, 0.15, 0.25), 0.001);
        var heir = new Candidate("h", true, 0, 1, false, 0, 0);
        var kin = new Candidate("k", true, 1, 1, false, 0, 0);
        double hs = DynastyMath.standingScore("republic", heir, DynastyMath.effectiveBonus(true, 0.15, 0.25));
        double ks = DynastyMath.standingScore("republic", kin, DynastyMath.effectiveBonus(false, 0.15, 0.25));
        assertTrue(hs > ks); // same standing inputs: the heir tier wins
    }
    @Test void familyLoyaltyExclusions() {
        assertFalse(DynastyMath.canJoinPlotAgainst(true));   // kin never plot against kin
        assertTrue(DynastyMath.canJoinPlotAgainst(false));
        assertFalse(DynastyMath.heirCoupsHolder(true));      // heirs don't coup their own holder
        assertTrue(DynastyMath.recruitmentChanceVsFamily(0.5, 0.4) < 0.5);
        assertTrue(DynastyMath.migrationStayBonus(true, 0.35) > 0);
        assertEquals(0.0, DynastyMath.migrationStayBonus(false, 0.35), 0.001);
    }
    @Test void fixedBloodlineNoCompoundingNoDilution() {
        // SETTLED (Tyler 2026-11-27): FIXED, equal, forever.
        assertEquals(1.0, DynastyMath.generationFactor(0), 0.001);
        assertEquals(1.0, DynastyMath.generationFactor(1), 0.001);
        assertEquals(1.0, DynastyMath.generationFactor(7), 0.001);
    }
    @Test void dualStandingShapeAndPermanence() {
        var st = DynastyMath.standings("facA", "facB", "House A", "House B");
        assertEquals(2, st.size());
        assertTrue(st.get(0).active()); assertEquals("facA", st.get(0).factionId());
        assertFalse(st.get(1).active()); assertEquals("facB", st.get(1).factionId()); // dormant claim in the other parent's faction
        // Permanence: standings derive from BIRTH data only — recomputation is identical regardless of the parents' later marital state.
        assertEquals(st, DynastyMath.standings("facA", "facB", "House A", "House B"));
        var same = DynastyMath.standings("facA", "facA", "House A", "House A");
        assertEquals(1, same.size()); // same-faction parents: one standing
        var activated = DynastyMath.activate(st.get(1), "facB");
        assertTrue(activated.active()); // dormant claim activates on joining that faction
    }
    @Test void unionTriggerFixtures() {
        assertTrue(UnionMath.unionTrigger("heir-1", "heir-1"));
        assertFalse(UnionMath.unionTrigger("heir-1", "heir-2"));
        assertFalse(UnionMath.unionTrigger(null, null));
        assertEquals("facB", UnionMath.juniorPartner("facA", 10, "facB", 4));
        assertTrue(UnionMath.unionSurvivesSuccession("heir-1", "heir-1"));
        assertFalse(UnionMath.unionSurvivesSuccession("heir-1", "heir-2")); // a different heir ends it cleanly
        assertTrue(UnionMath.integrationUnlocked(1, 70, 65, 60));
        assertFalse(UnionMath.integrationUnlocked(0, 90, 90, 60));
        assertFalse(UnionMath.integrationUnlocked(2, 90, 40, 60));
    }
    @Test void twoChannelsIndependent() {
        var both = DynastyMath.channels(true, 0.15, 3, 0.02, 0.10);
        assertEquals(0.15, both.bloodline(), 0.001);
        assertEquals(0.06, both.office(), 0.001);
        var stripped = DynastyMath.channels(true, 0.15, 0, 0.02, 0.10);   // title lost
        assertEquals(0.0, stripped.office(), 0.001);                       // Channel 2 vanishes
        assertEquals(0.15, stripped.bloodline(), 0.001);                   // Channel 1 untouched
        var noLine = DynastyMath.channels(false, 0.15, 3, 0.02, 0.10);     // line stripped
        assertEquals(0.0, noLine.bloodline(), 0.001);
        assertEquals(0.06, noLine.office(), 0.001);                        // office unaffected
    }
    @Test void fosterRules() {
        assertEquals("FOSTERED", FosterMath.statusFor(true, false));
        assertEquals("PRIVILEGED_HOSTAGE", FosterMath.statusFor(true, true));   // war converts the ward automatically — and only war does
        assertEquals("", FosterMath.statusFor(false, true));
        assertFalse(FosterMath.captureAllowed("PRIVILEGED_HOSTAGE"));
        assertFalse(FosterMath.captureAllowed("FOSTERED"));
        assertTrue(FosterMath.captureAllowed(""));
        assertTrue(FosterMath.returnsAtAdulthood(true, false, false));
        assertFalse(FosterMath.returnsAtAdulthood(true, true, false));  // stays by mutual agreement — legal, recorded
        assertFalse(FosterMath.returnsAtAdulthood(true, false, true));  // majority does not dissolve the pledge in war
        assertEquals("HIGHEST", FosterMath.harmClass());
        // release paths: peace (default return), exchange, raid — never recall, never escape
        assertTrue(FosterMath.releaseAllowed("PRIVILEGED_HOSTAGE", "PEACE_TERMS"));
        assertTrue(FosterMath.releaseAllowed("PRIVILEGED_HOSTAGE", "EXCHANGE"));
        assertTrue(FosterMath.releaseAllowed("PRIVILEGED_HOSTAGE", "RESCUE_RAID"));
        assertFalse(FosterMath.releaseAllowed("PRIVILEGED_HOSTAGE", "UNILATERAL_RECALL"));
        assertFalse(FosterMath.releaseAllowed("PRIVILEGED_HOSTAGE", "ESCAPE"));
        assertTrue(FosterMath.upkeepOwed("PRIVILEGED_HOSTAGE"));
        // harm ordering: privileged hostage > named kin > civilian > soldier
        assertTrue(FosterMath.harmWeight("PRIVILEGED_HOSTAGE") > FosterMath.harmWeight("NAMED_KIN"));
        assertTrue(FosterMath.harmWeight("NAMED_KIN") > FosterMath.harmWeight("CIVILIAN"));
        assertTrue(FosterMath.harmWeight("CIVILIAN") > FosterMath.harmWeight("SOLDIER"));
    }
    @Test void heraldryDefaultsAndQuartering() {
        var a = HeraldryMath.defaultArms("Berberian");
        assertEquals(a, HeraldryMath.defaultArms("Berberian"));      // deterministic from the house name
        assertNotEquals(a, HeraldryMath.defaultArms("Otherhouse"));
        var q = HeraldryMath.quarter(a, HeraldryMath.defaultArms("Otherhouse"));
        assertEquals(a.get(0), q.get(0));                            // senior base kept
        assertTrue(q.size() <= 7);                                   // vanilla banner layer cap
        assertTrue(q.size() > a.size() || a.size() >= 7);            // quartering adds the junior's charges
    }
    @Test void lineRecomputesOnGovernmentChange() {
        var fam = family();
        var asMonarchy = DynastyMath.lineOrder("monarchy", fam, null);
        var asRepublic = DynastyMath.lineOrder("republic", fam, null);
        assertNotEquals(asMonarchy, asRepublic); // same family, different truth under a different constitution
        assertEquals("kin-eldest", asMonarchy.get(0));
    }
}
