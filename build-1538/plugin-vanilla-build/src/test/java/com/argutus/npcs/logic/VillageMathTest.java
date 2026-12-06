package com.argutus.npcs.logic;

import com.argutus.npcs.model.Town;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §64 (1.5.22): village polities — founding preference, stock,
 * the leaning ledger, acceptance, seizure, culture (copied and
 * relayed, never originated), the village church, the census,
 * and the blank-vernacular style rule.
 */
class VillageMathTest {

    // ------------------------------------------------------------ founding & stock

    @Test void villageSiteBeatsEarlierRawSite() {
        assertEquals(4, VillageMath.preferredSite(1, 4), "a village found later in the window is preferred");
        assertEquals(1, VillageMath.preferredSite(1, -1), "no village in the window: the first raw site stands");
        assertEquals(-1, VillageMath.preferredSite(-1, -1));
        assertEquals(0, VillageMath.preferredSite(-1, 0));
    }

    @Test void villageBedStockFeedsCapacity() {
        assertEquals(7, VillageMath.freeVillageBeds(9, 2), "standing beds minus citizens bedded in them");
        assertEquals(0, VillageMath.freeVillageBeds(3, 5), "never negative");
        // A destroyed-bed rescan lowers the stock, and capacity follows it down.
        assertEquals(2, VillageMath.freeVillageBeds(4, 2));
    }

    @Test void stockAppraisalScalesTheBuyout() {
        assertEquals(9 * 25 + 4 * 60, VillageMath.stockAppraisal(9, 4, 25, 60), 0.001);
        assertEquals(0, VillageMath.stockAppraisal(0, 0, 25, 60), 0.001);
    }

    @Test void footprintMajorityIsStrictlyMoreThanHalf() {
        assertEquals(9, VillageMath.footprintChunks(1));
        assertTrue(VillageMath.majorityHeld(5, 9));
        assertFalse(VillageMath.majorityHeld(4, 9));
    }

    // ------------------------------------------------------------ leaning: real flows only

    @Test void moneyPointsScaleWithTheBuyoutPrice() {
        // Appraisal 400, multiple 1.0, threshold 100: a 400 gift earns the whole threshold; 100 earns a quarter.
        assertEquals(100, VillageMath.moneyPoints(400, 400, 1.0, 100), 0.01);
        assertEquals(25, VillageMath.moneyPoints(100, 400, 1.0, 100), 0.01);
        assertEquals(0, VillageMath.moneyPoints(0, 400, 1.0, 100), 0.01);
    }

    @Test void accrualIsCappedPerVector() {
        Map<String, Double> ledger = new HashMap<>();
        VillageMath.accrue(ledger, "f1", VillageMath.Vector.FOOD, 55, 60);
        assertEquals(60, VillageMath.accrue(ledger, "f1", VillageMath.Vector.FOOD, 55, 60), 0.001);
        assertEquals(60, VillageMath.total(ledger, "f1"), 0.001);
    }

    @Test void foodGratitudeDecays() {
        Map<String, Double> ledger = new HashMap<>();
        VillageMath.accrue(ledger, "f1", VillageMath.Vector.FOOD, 40, 60);
        VillageMath.accrue(ledger, "f1", VillageMath.Vector.MONEY, 40, 100);
        VillageMath.decayFood(ledger, 0.5);
        assertEquals(20, VillageMath.points(ledger, "f1", VillageMath.Vector.FOOD), 0.001);
        assertEquals(40, VillageMath.points(ledger, "f1", VillageMath.Vector.MONEY), 0.001, "decay touches food only");
        VillageMath.decayFood(ledger, 0.0);
        assertEquals(0, VillageMath.points(ledger, "f1", VillageMath.Vector.FOOD), 0.001, "a faded gift is gone");
    }

    @Test void proximityAloneCanNeverReachTheThreshold() {
        double atDoorstep = VillageMath.proximityPoints(0, 96, 30);
        assertEquals(30, atDoorstep, 0.001);
        assertTrue(atDoorstep < 100, "the proximity cap sits below the annexation threshold by construction");
        assertEquals(0, VillageMath.proximityPoints(96, 96, 30), 0.001, "range edge = nothing");
        assertEquals(0, VillageMath.proximityPoints(500, 96, 30), 0.001);
    }

    @Test void kinshipCountsChildrenDouble() {
        assertEquals(3 * 2 + 2 * 2 * 2, VillageMath.kinshipPoints(3, 2, 2, 20), 0.001);
        assertEquals(20, VillageMath.kinshipPoints(50, 50, 2, 20), 0.001, "capped — slowest and smallest");
    }

    // ------------------------------------------------------------ acceptance & seizure

    @Test void peacefulAnnexationNeedsThresholdAndMargin() {
        Map<String, Double> totals = Map.of("f1", 120.0, "f2", 80.0);
        assertEquals("f1", VillageMath.peacefulLeader(totals, 100, 25, List.of()), "120 ≥ 100 and leads by 40 ≥ 25");
        assertNull(VillageMath.peacefulLeader(totals, 100, 50, List.of()), "a 40 lead fails a 50 margin");
        assertNull(VillageMath.peacefulLeader(Map.of("f1", 90.0), 100, 25, List.of()), "below threshold");
        assertNull(VillageMath.peacefulLeader(Map.of("f1", 130.0, "f2", 120.0), 100, 25, List.of()), "no clear lead, no union");
        assertNull(VillageMath.peacefulLeader(Map.of(), 100, 25, List.of()));
    }

    @Test void peaceBarredFactionCanNeverWinPeacefully() {
        Map<String, Double> totals = Map.of("seizer", 500.0, "other", 130.0);
        assertEquals("other", VillageMath.peacefulLeader(totals, 100, 25, List.of("seizer")),
                "the barred seizer is skipped entirely — the peaceful road back is closed to them");
        assertNull(VillageMath.peacefulLeader(Map.of("seizer", 500.0), 100, 25, List.of("seizer")));
    }

    @Test void seizureNeedsCenterMajorityAndStamina() {
        assertTrue(VillageMath.forceReady(true, 5, 9, 3, 3));
        assertFalse(VillageMath.forceReady(false, 9, 9, 9, 3), "no center, no seizure");
        assertFalse(VillageMath.forceReady(true, 4, 9, 9, 3), "no majority, no seizure");
        assertFalse(VillageMath.forceReady(true, 5, 9, 2, 3), "not sustained, no seizure");
    }

    @Test void seizureZeroesPeacefulLeaningAndUnrestRuns() {
        Map<String, Double> ledger = new HashMap<>();
        VillageMath.accrue(ledger, "f1", VillageMath.Vector.MONEY, 50, 100);
        VillageMath.accrue(ledger, "f1", VillageMath.Vector.FOOD, 30, 60);
        VillageMath.accrue(ledger, "f2", VillageMath.Vector.FOOD, 30, 60);
        VillageMath.zeroPeaceful(ledger, "f1");
        assertEquals(0, VillageMath.total(ledger, "f1"), 0.001);
        assertEquals(30, VillageMath.total(ledger, "f2"), 0.001, "rivals keep their leaning");
        assertTrue(VillageMath.unrestActive(12, 12));
        assertFalse(VillageMath.unrestActive(12, 13));
        assertFalse(VillageMath.unrestActive(-1, 3));
    }

    // ------------------------------------------------------------ culture: copied, relayed, never originated

    @Test void blankVillageHasNoCulture() {
        assertEquals("", VillageMath.determineCulture(Map.of(), Map.of(), Map.of(), ""),
                "no heritage, no pressure — blank. There is no seeded pick (Tyler 14:41 correction).");
        assertEquals("", VillageMath.determineCulture(null, null, null, ""));
    }

    @Test void cultureDeterminationHeritageVsPressureAndTieToHeritage() {
        // Pressure alone can name a culture (a copied one — the source gov is the neighbour's).
        assertEquals("monarchy", VillageMath.determineCulture(Map.of(), Map.of(), Map.of("monarchy", 5.0), ""));
        // Heritage outweighs equal pressure on a tie: the past outranks the present.
        assertEquals("feudal", VillageMath.determineCulture(
                Map.of("feudal", 10.0), Map.of(), Map.of("monarchy", 10.0), ""));
        // Straight argmax otherwise.
        assertEquals("monarchy", VillageMath.determineCulture(
                Map.of("feudal", 10.0), Map.of(), Map.of("monarchy", 25.0), ""));
        // The floor counts as heritage (a long holding's remnant).
        assertEquals("feudal", VillageMath.determineCulture(
                Map.of(), Map.of("feudal", 8.0), Map.of("monarchy", 8.0), ""));
    }

    @Test void heritageDecaysTowardItsFloorAndNoFurther() {
        Map<String, Double> heritage = new HashMap<>(Map.of("feudal", 100.0, "junta", 3.0));
        Map<String, Double> floors = new HashMap<>(Map.of("feudal", 20.0));
        VillageMath.decayHeritage(heritage, floors, 5);
        assertEquals(95, heritage.get("feudal"), 0.001);
        assertFalse(heritage.containsKey("junta"), "an unfloored remnant can fade entirely");
        for (int i = 0; i < 40; i++) VillageMath.decayHeritage(heritage, floors, 5);
        assertEquals(20, heritage.get("feudal"), 0.001, "the stamped floor never decays");
    }

    @Test void longHoldingStampsAPermanentFloor() {
        Map<String, Double> heritage = new HashMap<>(Map.of("feudal", 80.0));
        Map<String, Double> floors = new HashMap<>();
        VillageMath.stampFloor(heritage, floors, "feudal", 10, 30, 0.25);
        assertTrue(floors.isEmpty(), "too short a holding stamps nothing");
        VillageMath.stampFloor(heritage, floors, "feudal", 30, 30, 0.25);
        assertEquals(20, floors.get("feudal"), 0.001);
    }

    @Test void flipNeedsMarginAndSustainedDays() {
        Map<String, Double> heritage = Map.of("feudal", 40.0);
        Map<String, Double> weak = Map.of("monarchy", 50.0);   // 50 < 40 × 1.5 — no challenge
        Map<String, Double> strong = Map.of("monarchy", 61.0); // 61 > 60 — challenge lives
        assertEquals(0, VillageMath.challengeStreak("feudal", heritage, Map.of(), weak, 1.5, 3),
                "a weak challenge resets the streak, however long it ran before");
        int streak = 0;
        for (int day = 0; day < 6; day++) streak = VillageMath.challengeStreak("feudal", heritage, Map.of(), strong, 1.5, streak);
        assertEquals(6, streak);
        streak = VillageMath.challengeStreak("feudal", heritage, Map.of(), strong, 1.5, streak);
        assertEquals(7, streak, "seven sustained days — the caller flips at the configured run");
        // A flip never zeroes the old culture: heritage maps are inputs, untouched by the streak judge.
        assertEquals(40, heritage.get("feudal"), 0.001);
    }

    @Test void relayedPressureIsAttenuatedFactionPressure() {
        double direct = VillageMath.pressureFor(48, 96, 10);
        double relayed = direct * 0.5; // the manager's relay factor — a carrier, not a centre
        assertTrue(relayed < direct);
        // And what a village relays is still denominated in the ORIGINAL faction's government type:
        assertEquals("monarchy", VillageMath.determineCulture(Map.of(), Map.of(), Map.of("monarchy", relayed), ""),
                "the score's key is the source government — the village originates no type of its own");
    }

    // ------------------------------------------------------------ style resolution (blank vernacular rule)

    @Test void blankVillageResolvesToBiomePaletteWithNoLandmark() {
        var r = VillageMath.resolveStyle(true, "", "fascist", "DESERT");
        assertEquals(VillageMath.StyleKind.VERNACULAR, r.kind());
        assertEquals("SANDSTONE", r.palettePrimary());
        assertFalse(r.landmarkAllowed(), "landmarks are cultural statements — a blank village has none");
        assertEquals("OAK_PLANKS", VillageMath.resolveStyle(true, "", "fascist", "PLAINS").palettePrimary());
        assertEquals("SPRUCE_PLANKS", VillageMath.resolveStyle(true, "", "fascist", "TAIGA").palettePrimary());
    }

    @Test void copiedCultureBuildsInItsOwnRowAndOrdinaryTownsAreUnchanged() {
        var copied = VillageMath.resolveStyle(true, "monarchy", "fascist", "PLAINS");
        assertEquals(VillageMath.StyleKind.CULTURE, copied.kind());
        assertEquals("monarchy", copied.governmentId(), "the copied culture's §19 row, not the holder's");
        assertTrue(copied.landmarkAllowed());
        var ordinary = VillageMath.resolveStyle(false, "", "fascist", "PLAINS");
        assertEquals(VillageMath.StyleKind.COMMISSIONER, ordinary.kind());
        assertEquals("fascist", ordinary.governmentId(), "ordinary faction towns behave exactly as before §64");
        // Mid-queue copy: the NEXT project resolves to the copied row (resolution happens per project, at start).
        assertEquals(VillageMath.StyleKind.VERNACULAR, VillageMath.resolveStyle(true, "", "fascist", "PLAINS").kind());
        assertEquals(VillageMath.StyleKind.CULTURE, VillageMath.resolveStyle(true, "feudal", "fascist", "PLAINS").kind());
    }

    @Test void paletteSubstitutionSwapsStyleMaterialsOnly() {
        assertEquals("SANDSTONE", VillageMath.substitutePalette("BRICKS", "BRICKS", "SANDSTONE", "CUT_SANDSTONE"),
                "the layout's primary becomes the palette wall");
        assertEquals("CUT_SANDSTONE", VillageMath.substitutePalette("STONE_BRICKS", "BRICKS", "SANDSTONE", "CUT_SANDSTONE"),
                "other structural stone becomes the palette secondary");
        assertEquals("OAK_LOG", VillageMath.substitutePalette("OAK_LOG", "BRICKS", "SANDSTONE", "CUT_SANDSTONE"),
                "logs stay logs — the vernacular keeps its timber");
        assertEquals("GLASS", VillageMath.substitutePalette("GLASS", "BRICKS", "SANDSTONE", "CUT_SANDSTONE"));
    }

    // ------------------------------------------------------------ the village church

    @Test void unclaimedChurchAccruesNothing() {
        var facts = new VillageMath.ChurchFacts(0, Map.of(), "");
        assertEquals("", VillageMath.churchHolder(facts, 10), "no resident citizens — the pulpit waits for a congregation");
        assertFalse(VillageMath.churchEarned(facts, "faith_a", 10));
        var noAdherents = new VillageMath.ChurchFacts(12, Map.of(), "");
        assertEquals("", VillageMath.churchHolder(noAdherents, 10), "residents without a faith earn nobody the church");
    }

    @Test void churchEarnedAtThePresenceThreshold() {
        // §F9's yardstick: 10% of the presence population. 1 adherent among 10 residents earns it.
        var facts = new VillageMath.ChurchFacts(10, Map.of("faith_a", 1), "");
        assertEquals("faith_a", VillageMath.churchHolder(facts, 10));
        assertTrue(VillageMath.churchEarned(facts, "faith_a", 10));
        var below = new VillageMath.ChurchFacts(11, Map.of("faith_a", 1), "");
        assertEquals("", VillageMath.churchHolder(below, 10), "1 of 11 is under the line");
    }

    @Test void displacementMustExceedTheIncumbent() {
        var tied = new VillageMath.ChurchFacts(10, Map.of("faith_a", 3, "faith_b", 3), "faith_a");
        assertEquals("faith_a", VillageMath.churchHolder(tied, 10), "a tie never displaces");
        var ahead = new VillageMath.ChurchFacts(10, Map.of("faith_a", 3, "faith_b", 4), "faith_a");
        assertEquals("faith_b", VillageMath.churchHolder(ahead, 10), "strictly greater share takes the pulpit (contested interval is the runtime's)");
        var weak = new VillageMath.ChurchFacts(100, Map.of("faith_a", 30, "faith_b", 5), "faith_a");
        assertEquals("faith_a", VillageMath.churchHolder(weak, 10), "a challenger under presence never displaces");
    }

    // ------------------------------------------------------------ census: refill, courtship, names

    @Test void refillScalesWithTheCensus() {
        var rich = VillageMath.dailyRefill(Map.of("farms", 3, "smithy", 1, "pens", 1, "shepherd", 1, "fisher", 1), 0.5, 25);
        var poor = VillageMath.dailyRefill(Map.of(), 0.5, 25);
        assertTrue(rich.foodUnits() > poor.foodUnits(), "farms feed the store faster than a bare well");
        assertTrue(rich.exportValue() > poor.exportValue(), "a smithy village exports more than three houses and a well");
        assertTrue(rich.exportValue() <= 25, "the export cap binds");
    }

    @Test void needsModifierCourtsWhatTheVillageLacks() {
        assertEquals(1.5, VillageMath.needsModifier(Map.of(), VillageMath.Vector.FOOD, 1.5), 0.001, "farmless: food courts harder");
        assertEquals(1.0, VillageMath.needsModifier(Map.of("farms", 2), VillageMath.Vector.FOOD, 1.5), 0.001);
        assertEquals(1.5, VillageMath.needsModifier(Map.of(), VillageMath.Vector.BUILDING, 1.5), 0.001, "smithless: building courts harder");
        assertEquals(1.5, VillageMath.needsModifier(Map.of(), VillageMath.Vector.TRADE, 1.5), 0.001);
        assertEquals(1.0, VillageMath.needsModifier(Map.of("smithy", 1), VillageMath.Vector.TRADE, 1.5), 0.001);
        assertEquals(1.0, VillageMath.needsModifier(Map.of(), VillageMath.Vector.MONEY, 1.5), 0.001, "money has no lacks-modifier");
    }

    @Test void villageNamesAreSeededAndUnique() {
        String a = VillageMath.villageName(42, List.of());
        assertEquals(a, VillageMath.villageName(42, List.of()), "the same seed names the same village");
        String b = VillageMath.villageName(42, List.of(a));
        assertNotEquals(a, b, "a taken name walks the pool");
        assertEquals(VillageMath.seedFor("world", 100, 200), VillageMath.seedFor("world", 100, 200));
        assertNotEquals(VillageMath.seedFor("world", 100, 200), VillageMath.seedFor("world", 101, 200));
    }

    // ------------------------------------------------------------ the record itself

    @Test void villageRecordRoundTripsFactionlessWithStockCultureAndChurch() {
        Town t = new Town();
        t.id = "village-1"; t.factionId = ""; t.name = "Millbrook"; t.centerRef = "world;10;64;10";
        t.village = true; t.villageOrigin = true;
        t.villageBeds = 9; t.villageHouses = 4;
        t.villageBedRefs = new java.util.ArrayList<>(List.of("world;1;64;1", "world;2;64;2"));
        t.villagePurse = 123.5; t.villageFood = 33;
        t.villageCensus = new java.util.LinkedHashMap<>(Map.of("farms", 3, "smithy", 1));
        t.leaning = new java.util.LinkedHashMap<>(Map.of("f1|FOOD", 12.5));
        t.culture = "feudal";
        t.cultureHeritage = new java.util.LinkedHashMap<>(Map.of("feudal", 40.0));
        t.cultureFloor = new java.util.LinkedHashMap<>(Map.of("feudal", 10.0));
        t.churchPresent = true; t.churchFaith = "faith_a";
        Town back = Town.fromMap(t.toMap());
        assertTrue(back.village); assertTrue(back.villageOrigin);
        assertEquals("", back.factionId, "a free village is factionless — and the record must survive the round trip");
        assertEquals(9, back.villageBeds); assertEquals(4, back.villageHouses);
        assertEquals(List.of("world;1;64;1", "world;2;64;2"), back.villageBedRefs);
        assertEquals(123.5, back.villagePurse, 0.001); assertEquals(33, back.villageFood);
        assertEquals(3, back.villageCensus.get("farms"));
        assertEquals(12.5, back.leaning.get("f1|FOOD"), 0.001);
        assertEquals("feudal", back.culture);
        assertEquals(40.0, back.cultureHeritage.get("feudal"), 0.001);
        assertEquals(10.0, back.cultureFloor.get("feudal"), 0.001);
        assertTrue(back.churchPresent); assertEquals("faith_a", back.churchFaith);
        // Annexation changes allegiance only: culture scores ride through untouched.
        back.factionId = "f9"; back.village = false;
        Town again = Town.fromMap(back.toMap());
        assertEquals("feudal", again.culture);
        assertEquals(40.0, again.cultureHeritage.get("feudal"), 0.001);
    }

    @Test void legacyTownHasNoVillageState() {
        Town back = Town.fromMap(new java.util.LinkedHashMap<>(Map.of("id", "f1", "faction", "f1", "name", "Capital")));
        assertFalse(back.village); assertFalse(back.villageOrigin);
        assertEquals(0, back.villageBeds); assertTrue(back.villageBedRefs.isEmpty());
        assertTrue(back.leaning.isEmpty()); assertEquals("", back.culture);
        assertTrue(back.cultureHeritage.isEmpty()); assertFalse(back.churchPresent);
    }
}
