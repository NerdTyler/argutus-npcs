package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.TourismMath.*;

/**
 * §63 (NPCs 1.5.21, Tyler orders 2026-11-29 14:20–14:23 EST: tourism
 * "for rp and also npcs to spend money"; returning tourists "sometimes
 * mention where they visited and how it went"; "build it").
 * The pinned rules: a poor citizen never travels; war and home
 * destinations are never picked; spend never exceeds the purse or
 * the daily cap; the verdict reflects the spend band; the cooldown
 * is respected to the day.
 */
class TourismMathTest {

    private static DestFacts dest(String id, boolean home, boolean war, boolean crisis,
                                  boolean cap, boolean great, boolean holy, boolean tour,
                                  boolean market, boolean city) {
        return new DestFacts(id, home, war, crisis, cap, great, holy, tour, market, city, false, false);
    }

    private static DestFacts plain(String id) { return dest(id, false, false, false, false, false, false, false, true, false); }

    // §64 (1.5.22): a free village / village-origin town with a held church or a
    // standing library offers the minor VILLAGE_SIGHT draw — village scale only.
    @Test void villageSightIsAMinorDraw() {
        var v = new DestFacts("v1", false, false, false, false, false, false, false, false, false, true, false);
        assertEquals(Draw.VILLAGE_SIGHT.weight, v.weight());
        assertEquals(Draw.VILLAGE_SIGHT, v.headlineDraw());
        assertTrue(v.eligible(), "a village with a sight is a real destination");
        var bare = new DestFacts("v2", false, false, false, false, false, false, false, false, false, false, false);
        assertEquals(0, bare.weight());
        assertFalse(bare.eligible(), "a village with nothing to see draws nobody");
        var unrest = new DestFacts("v3", false, false, true, false, false, false, false, false, false, true, false);
        assertFalse(unrest.eligible(), "a village under seizure unrest is no holiday");
    }

    // ------------------------------------------------------------ eligibility

    @Test void poorCitizenNeverTravels() {
        assertFalse(citizenEligible(39.99, 40, "ACTIVE", false, false, false, false, 10, -1));
        assertTrue(citizenEligible(40, 40, "ACTIVE", false, false, false, false, 10, -1));
    }

    @Test void stateAndStatusGatesHold() {
        assertFalse(citizenEligible(100, 40, "ON_STRIKE", false, false, false, false, 10, -1));
        assertFalse(citizenEligible(100, 40, "PRISONER", false, true, false, false, 10, -1));
        assertFalse(citizenEligible(100, 40, "ACTIVE", true, false, false, false, 10, -1));  // child
        assertFalse(citizenEligible(100, 40, "ACTIVE", false, false, true, false, 10, -1));  // home crisis
        assertFalse(citizenEligible(100, 40, "ACTIVE", false, false, false, true, 10, -1));  // already out
        assertTrue(citizenEligible(100, 40, "IDLE", false, false, false, false, 10, -1));
    }

    @Test void cooldownRespectedToTheDay() {
        // Cooldown runs THROUGH its last day; travel resumes the day after.
        assertTrue(cooldownActive(24, 24));
        assertFalse(cooldownActive(25, 24));
        assertFalse(citizenEligible(100, 40, "ACTIVE", false, false, false, false, 24, 24));
        assertTrue(citizenEligible(100, 40, "ACTIVE", false, false, false, false, 25, 24));
        assertFalse(cooldownActive(0, -1)); // never travelled
    }

    // ------------------------------------------------------------ destinations

    @Test void homeTownNeverPicked() {
        var home = dest("home", true, false, false, true, true, true, true, true, true); // every draw, still home
        assertFalse(home.eligible());
        assertNull(pickDestination(List.of(home), 0.0));
        assertEquals("away", pickDestination(List.of(home, plain("away")), 0.0).townId());
    }

    @Test void warDestinationExcluded() {
        var war = dest("war", false, true, false, true, true, false, false, false, false);
        assertFalse(war.eligible());
        assertNull(pickDestination(List.of(war), 0.5));
        var crisis = dest("sick", false, false, true, false, true, false, false, false, false);
        assertFalse(crisis.eligible());
    }

    @Test void drawlessTownNeverPicked() {
        var dull = dest("dull", false, false, false, false, false, false, false, false, false);
        assertEquals(0, dull.weight());
        assertNull(pickDestination(List.of(dull), 0.0));
    }

    @Test void weightedPickFavorsTheBiggerDraw() {
        var market = plain("market");                                   // weight 2
        var great = dest("great", false, false, false, false, true, false, false, false, false); // weight 4
        // Total 6: rolls under 2/6 land on the first listed (market), above on the great work.
        assertEquals("market", pickDestination(List.of(market, great), 0.1).townId());
        assertEquals("great", pickDestination(List.of(market, great), 0.9).townId());
        assertEquals(Draw.GREAT_PROJECT, great.headlineDraw());
        assertEquals(6, market.weight() + great.weight());
    }

    @Test void headlineDrawIsTheStrongestDraw() {
        var both = dest("both", false, false, false, true, false, false, false, true, false);
        assertEquals(Draw.CAPITAL, both.headlineDraw()); // capital (3) outranks market (2)
        var cityOnly = dest("city", false, false, false, false, false, false, false, false, true);
        assertEquals(Draw.CITY, cityOnly.headlineDraw());
    }

    // ------------------------------------------------------------ the trip

    @Test void stayDaysStayInRange() {
        assertEquals(1, stayDays(0.0, 1, 2));
        assertEquals(2, stayDays(0.99, 1, 2));
        assertEquals(1, stayDays(0.5, 1, 1));
        assertEquals(3, stayDays(0.0, 3, 3));
    }

    @Test void spendNeverExceedsPurseOrCap() {
        assertEquals(15.0, dailySpend(1000, 15, 0.25));   // the cap binds the rich
        assertEquals(10.0, dailySpend(40, 15, 0.25));     // the purse fraction binds at the floor
        assertEquals(5.0, dailySpend(5, 15, 1.0));        // never more than the purse holds
        assertEquals(0.0, dailySpend(0.50, 15, 0.25));    // a purse under 1 ends the stay
        assertEquals(0.0, dailySpend(0, 15, 0.25));
        assertTrue(dailySpend(41, 15, 0.25) <= 15.0);
    }

    @Test void spendBandReflectsTheActualSpend() {
        assertEquals(SpendBand.BARGAIN, spendBand(10, 2, 15));  // avg 5/day vs cap 15
        assertEquals(SpendBand.FAIR, spendBand(20, 2, 15));     // avg 10/day
        assertEquals(SpendBand.PRICEY, spendBand(28, 2, 15));   // avg 14/day
        assertEquals(SpendBand.FAIR, spendBand(0, 0, 15));      // degenerate inputs stay neutral
    }

    @Test void roadTroubleNeedsAHardRoad() {
        assertFalse(roadTrouble(2));
        assertTrue(roadTrouble(3));
    }

    // ------------------------------------------------------------ the story

    @Test void verdictNamesTheDestinationAndKeysToTheSpend() {
        String bargain = verdictLine("Portside", Draw.MARKET, SpendBand.BARGAIN, 1, false, 0);
        assertTrue(bargain.contains("Portside"));
        assertTrue(bargain.contains("market"));
        assertTrue(bargain.contains("barely felt it"));
        String pricey = verdictLine("Highspire", Draw.HOLY_SITE, SpendBand.PRICEY, 2, true, 1);
        assertTrue(pricey.contains("Highspire"));
        assertTrue(pricey.contains("temple"));
        assertTrue(pricey.contains("saw my purse coming"));
        assertTrue(pricey.contains("trial")); // the long road is part of the story
        // Every phrasing variant names the destination.
        for (int v = 0; v < 3; v++) assertTrue(verdictLine("Dunmar", Draw.CAPITAL, SpendBand.FAIR, 2, false, v).contains("Dunmar"));
    }

    @Test void gazetteLineCarriesTheFactionScopeNames() {
        String line = gazetteLine("Aldo", "Rookery", "Argutus", "Portside", Draw.MARKET, SpendBand.FAIR, 2);
        assertTrue(line.contains("Aldo of Rookery (Argutus) returned from Portside"));
        assertTrue(line.contains("market"));
    }

    @Test void chanceRollIsClamped() {
        assertTrue(rollSucceeds(0.0, 0.05));
        assertFalse(rollSucceeds(0.5, 0.05));
        assertTrue(rollSucceeds(0.99, 1.0));
        assertFalse(rollSucceeds(0.0, 0.0));
    }
}
