package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.npcs.logic.InjuryMath.*;
import com.argutus.npcs.logic.PopulationTiers.Tier;
import com.argutus.npcs.model.*;
import java.util.*;

/**
 * §66 (1.5.24) INJURY, HEALING & TAVERNS — Tyler 2026-11-29 15:33–15:38 EST.
 * Pins: the danger table's shape (real work, real risk — no death dice),
 * the settled recovery law (natural + slow everywhere; care accelerates,
 * never gates), THE DEATH RULE with its number (two injuries survived;
 * the third kills unless staffed care carries the gamble; a fourth
 * always kills), the fee rail and the 11-government healthcare table,
 * the planner's new buildings, and the tavern accelerator's three
 * channels (spend / tourism / arrivals — all velocity, no conjuring).
 */
class Section66Test {

    // ------------------------------------------------------------ danger: real work, real risk

    @Test void dangerFollowsTheWork() {
        assertTrue(InjuryMath.dangerFor(NpcRole.MINER) > InjuryMath.dangerFor(NpcRole.FARMER));
        assertTrue(InjuryMath.dangerFor(NpcRole.DIGGER) > InjuryMath.dangerFor(NpcRole.WOODCUTTER));
        assertTrue(InjuryMath.dangerFor(NpcRole.WOODCUTTER) > InjuryMath.dangerFor(NpcRole.SHOPKEEPER));
        assertTrue(InjuryMath.dangerFor(NpcRole.GUARD) > InjuryMath.dangerFor(NpcRole.BAKER));
        assertEquals(0.0, InjuryMath.dangerFor(NpcRole.RESIDENT), "residents do not work — no roll");
        // A city-month sanity bound: the hottest trade still works most days unhurt.
        assertTrue(InjuryMath.dangerFor(NpcRole.MINER) < 0.05);
    }

    @Test void exposureMultipliesRealDanger() {
        assertEquals(1.0, InjuryMath.exposureMult(false, false, false), 1e-9);
        assertTrue(InjuryMath.exposureMult(true, true, false) > InjuryMath.exposureMult(false, true, false),
                "war exposes guards most");
        assertTrue(InjuryMath.exposureMult(false, false, true) > 1.0, "a force-held town is dangerous ground");
        assertTrue(InjuryMath.injuredToday(0.018, 1.0, 0.017));
        assertFalse(InjuryMath.injuredToday(0.018, 1.0, 0.5));
    }

    @Test void severityBands() {
        assertEquals(Severity.MINOR, InjuryMath.severityFor(0.0));
        assertEquals(Severity.MINOR, InjuryMath.severityFor(0.59));
        assertEquals(Severity.SERIOUS, InjuryMath.severityFor(0.60));
        assertEquals(Severity.SERIOUS, InjuryMath.severityFor(0.89));
        assertEquals(Severity.GRIEVOUS, InjuryMath.severityFor(0.90));
        assertEquals(Severity.GRIEVOUS, InjuryMath.severityFor(0.999));
    }

    // ------------------------------------------------------------ the settled recovery law

    @Test void careAcceleratesNeverGates() {
        // Same injury, same body: home is the slowest legal road and it still ends.
        int home = InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.HOME, 0.7, false);
        int unstaffed = InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.STATION_UNSTAFFED, 0.7, false);
        int temple = InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.TEMPLE, 0.7, false);
        int station = InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.STATION, 0.7, false);
        assertTrue(home > unstaffed && unstaffed > temple && temple > station,
                "home > unstaffed > temple > staffed station, always");
        assertTrue(home >= 1 && station >= 1);
        // Severity scales; frailty scales; the road day is real.
        assertTrue(InjuryMath.recoveryDays(Severity.GRIEVOUS, 0, Care.HOME, 0.7, false)
                > InjuryMath.recoveryDays(Severity.MINOR, 0, Care.HOME, 0.7, false));
        assertTrue(InjuryMath.recoveryDays(Severity.SERIOUS, 2, Care.HOME, 0.7, false) > home,
                "the mark makes the next mend slower");
        assertEquals(home + 1, InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.HOME, 0.7, true),
                "care in a sister town costs the §37 road day");
        // Government quality bends the mend a little, both ways.
        assertTrue(InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.HOME, 0.9, false)
                <= InjuryMath.recoveryDays(Severity.SERIOUS, 0, Care.HOME, 0.35, false));
    }

    // ------------------------------------------------------------ THE DEATH RULE (its number: three)

    @Test void twoInjuriesAreAlwaysSurvived() {
        for (Care care : Care.values()) {
            assertFalse(InjuryMath.thirdStrikeKills(1, care, 0.35, 0.0, 0.999));
            assertFalse(InjuryMath.thirdStrikeKills(2, care, 0.35, 0.0, 0.999),
                    "the second injury never kills, even at home under the worst care");
        }
    }

    @Test void theThirdKillsWithoutStaffedCare() {
        assertTrue(InjuryMath.thirdStrikeKills(3, Care.HOME, 0.9, 0.0, 0.0),
                "at home the third kills — even a lucky roll cannot save what no one treats");
        assertTrue(InjuryMath.thirdStrikeKills(3, Care.STATION_UNSTAFFED, 0.9, 0.0, 0.0),
                "a building without a healer is shelter, not treatment");
    }

    @Test void theThirdIsAGambleUnderStaffedCare() {
        double fascist = InjuryMath.thirdStrikeSurvivalChance(HealthMath.healthcareQuality("fascist"), 0.0);
        double techno = InjuryMath.thirdStrikeSurvivalChance(HealthMath.healthcareQuality("technocracy"),
                InjuryMath.careFor("technocracy").survivalBonus());
        double warband = InjuryMath.thirdStrikeSurvivalChance(HealthMath.healthcareQuality("warband"), 0.0);
        assertTrue(techno > fascist && fascist > warband, "care quality orders the gamble");
        assertTrue(warband > 0.25 && techno < 0.9, "never hopeless, never certain");
        assertFalse(InjuryMath.thirdStrikeKills(3, Care.STATION, 0.9, 0.10, 0.0), "the best roll lives");
        assertTrue(InjuryMath.thirdStrikeKills(3, Care.STATION, 0.9, 0.10, 0.999), "the worst roll dies");
        assertFalse(InjuryMath.thirdStrikeKills(3, Care.TEMPLE, 0.7, 0.0, 0.0), "the temple door carries the same gamble");
    }

    @Test void theFourthAlwaysKills() {
        for (Care care : Care.values()) {
            assertTrue(InjuryMath.thirdStrikeKills(4, care, 0.9, 0.10, 0.0),
                    "no building and no roll saves a fourth injury");
            assertTrue(InjuryMath.thirdStrikeKills(7, care, 0.9, 0.10, 0.0));
        }
    }

    // ------------------------------------------------------------ fees + the healthcare table

    @Test void feesScaleWithSeverityAndPosture() {
        var republic = InjuryMath.careFor("republic");
        assertEquals(10, InjuryMath.feeFor(Severity.MINOR, republic, 10, 25, 50), 1e-9);
        assertEquals(25, InjuryMath.feeFor(Severity.SERIOUS, republic, 10, 25, 50), 1e-9);
        assertEquals(50, InjuryMath.feeFor(Severity.GRIEVOUS, republic, 10, 25, 50), 1e-9);
        assertEquals(31.25, InjuryMath.feeFor(Severity.SERIOUS, InjuryMath.careFor("oligarchy"), 10, 25, 50), 1e-9,
                "oligarchy clinics charge market prices");
        assertEquals(20, InjuryMath.feeFor(Severity.SERIOUS, InjuryMath.careFor("technocracy"), 10, 25, 50), 1e-9,
                "technocracy prices for efficiency");
    }

    @Test void healthcareTableCoversAllElevenGovernments() {
        for (String gov : List.of("fascist", "collective", "technocracy", "junta", "theocracy",
                "monarchy", "republic", "feudal", "oligarchy", "warband", "anarchist")) {
            var care = InjuryMath.careFor(gov);
            assertNotNull(care, gov);
            assertTrue(care.patientShare() >= 0 && care.patientShare() <= 1, gov);
            assertTrue(care.feeMult() > 0, gov);
        }
        // The characters hold: state monopolies, free wards, the faith's system, the market's clinics.
        assertEquals(Operate.STATE_ONLY, InjuryMath.careFor("fascist").operate());
        assertEquals(0.0, InjuryMath.careFor("collective").patientShare(), 1e-9, "free at the point of care");
        assertEquals(Operate.FAITH_FIRST, InjuryMath.careFor("theocracy").operate());
        assertEquals(Operate.PRIVATE_FREE, InjuryMath.careFor("oligarchy").operate());
        assertFalse(InjuryMath.careFor("fascist").templeRouted(), "the fascist state monopolises care");
        assertTrue(InjuryMath.careFor("anarchist").mutualAid(), "the neighbours carry a broke patient");
        assertTrue(InjuryMath.careFor("junta").guardPriority(), "military triage");
    }

    @Test void payerExceptionsLiveInsideTheTable() {
        var junta = InjuryMath.careFor("junta");
        assertEquals(0.0, InjuryMath.patientShareFor(junta, "junta", NpcRole.GUARD, Care.STATION, false), 1e-9,
                "the treasury pays for its own soldiers");
        assertEquals(1.0, InjuryMath.patientShareFor(junta, "junta", NpcRole.FARMER, Care.STATION, false), 1e-9,
                "civilians pay their own way under the junta");
        var theo = InjuryMath.careFor("theocracy");
        assertEquals(0.0, InjuryMath.patientShareFor(theo, "theocracy", NpcRole.FARMER, Care.TEMPLE, true), 1e-9,
                "an adherent at the temple is carried by the faith");
        assertEquals(1.0, InjuryMath.patientShareFor(theo, "theocracy", NpcRole.FARMER, Care.STATION, false), 1e-9,
                "a non-adherent at a secular station pays in full");
        assertEquals(0.0, InjuryMath.patientShareFor(theo, "theocracy", NpcRole.FARMER, Care.STATION, true), 1e-9,
                "an adherent's tithe already paid — the station carries them too");
    }

    @Test void stateOnlyGovernmentsNeverRoutePrivateStations() {
        assertFalse(InjuryMath.operatorAllowed(InjuryMath.careFor("fascist"), "COMPANY"));
        assertFalse(InjuryMath.operatorAllowed(InjuryMath.careFor("technocracy"), "PLAYER"));
        assertTrue(InjuryMath.operatorAllowed(InjuryMath.careFor("fascist"), "TOWN"));
        assertTrue(InjuryMath.operatorAllowed(InjuryMath.careFor("oligarchy"), "COMPANY"));
        assertTrue(InjuryMath.operatorAllowed(InjuryMath.careFor("republic"), "PLAYER"));
    }

    // ------------------------------------------------------------ the planner's new buildings

    private static List<String> templates(Tier tier, String gov, String doctrine) {
        return TownPlanner.buildQueue(tier, gov, doctrine, Set.of(), Map.of()).stream()
                .map(TownPlanner.Project::template).toList();
    }

    @Test void tavernStandsFromHamletUp() {
        assertTrue(templates(Tier.HAMLET, "republic", "").contains("TAVERN"));
        assertTrue(templates(Tier.TOWN, "fascist", "").contains("TAVERN"));
        assertTrue(templates(Tier.CITY, "monarchy", "").contains("TAVERN"));
        assertEquals(1, templates(Tier.CITY, "republic", "").stream().filter("TAVERN"::equals).count(),
                "one tavern per town — the queue carries a single standing house");
    }

    @Test void hospitalIsTownAndCityCivic() {
        assertFalse(templates(Tier.HAMLET, "republic", "").contains("HOSPITAL"),
                "a hamlet heals at home, at a temple, or down the road");
        assertTrue(templates(Tier.TOWN, "republic", "").contains("HOSPITAL"));
        assertTrue(templates(Tier.CITY, "republic", "").contains("HOSPITAL"));
    }

    @Test void temperanceAndAnarchyHold() {
        assertFalse(templates(Tier.TOWN, "republic", "ascetic").contains("TAVERN"),
                "the ascetic doctrine that removes the market row removes the tavern too");
        assertTrue(TownPlanner.buildQueue(Tier.CITY, "anarchist", "", Set.of(), Map.of()).isEmpty());
        var none = TownPlanner.buildQueue(Tier.NONE, "fascist", "", Set.of(), Map.of(), 3, 0);
        assertTrue(none.stream().allMatch(p -> p.template().equals("CITIZEN_HOUSE")),
                "the §62 bootstrap stays houses-only — no hospital, no tavern at NONE");
    }

    @Test void newBuildingsHaveBillsAndBodies() {
        var hospital = BuildMaterials.bill("HOSPITAL", "fascist");
        assertEquals(90, hospital.get("STONE_BRICKS"), "the §19 style resolves the hospital's primary");
        assertTrue(hospital.containsKey("RED_BED"), "bedding is on the bill (§75: real beds)");
        var tavern = BuildMaterials.bill("TAVERN", "republic");
        assertTrue(tavern.containsKey("BREWING_STAND") && tavern.containsKey("BARREL"));
        assertArrayEquals(new int[]{9, 7, 4}, Templates.footprint("HOSPITAL"));
        assertArrayEquals(new int[]{7, 5, 3}, Templates.footprint("TAVERN"));
        var ward = Templates.layout("HOSPITAL", "fascist");
        assertTrue(ward.stream().filter(s -> s.endsWith("RED_BED")).count() >= 8, "the ward has its beds (§75: two RED_BED entries per bed)");
        assertEquals(0, ward.stream().filter(s -> s.endsWith("WHITE_WOOL") || s.endsWith("RED_WOOL")).count(), "no wool bedding remains (§75)");
        var house = Templates.layout("TAVERN", "republic");
        assertTrue(house.stream().anyMatch(s -> s.endsWith("BREWING_STAND")));
        assertTrue(house.stream().filter(s -> s.endsWith("BARREL")).count() >= 2);
        // Designated capacity: a hospital's beds are its capacity; a tavern's seats are its.
        assertEquals(6, BuildingValidator.capacityFrom("HOSPITAL", Map.of("beds", 6)));
        assertEquals(9, BuildingValidator.capacityFrom("TAVERN", Map.of("seats", 9)));
    }

    // ------------------------------------------------------------ the tavern accelerator

    @Test void tavernSpendIsVelocityNotConjuring() {
        assertEquals(0.80, TavernMath.spendFraction(0.80, 0.10, false), 1e-9, "no tavern, no change");
        assertEquals(0.90, TavernMath.spendFraction(0.80, 0.10, true), 1e-9);
        assertEquals(0.95, TavernMath.spendFraction(0.93, 0.10, true), 1e-9,
                "the cap holds below the whole purse — citizens still retain something");
    }

    @Test void tavernTourismBonusStaysInsideThePurse() {
        assertEquals(2, TavernMath.stayDays(1, 1, true));
        assertEquals(1, TavernMath.stayDays(1, 1, false));
        assertEquals(22.5, TavernMath.spendCap(15, 1.5, true), 1e-9);
        assertEquals(15, TavernMath.spendCap(15, 1.5, false), 1e-9);
        // The §63 facts: a tavern town draws like a market town and talks like one.
        var f = new TourismMath.DestFacts("t", false, false, false, false, false, false, false, false, false, false, true);
        assertEquals(TourismMath.Draw.TAVERN.weight, f.weight());
        assertEquals(TourismMath.Draw.TAVERN, f.headlineDraw());
        assertTrue(f.eligible());
    }

    @Test void tavernArrivalsBuyOneChainRound() {
        assertEquals(3, TavernMath.chainRounds(3, false));
        assertEquals(4, TavernMath.chainRounds(3, true));
    }

    // ------------------------------------------------------------ the record carries the mark

    @Test void injuryFieldsRoundTripAndDefaultClean() {
        NpcRecord r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.MINER, OwnerType.FACTION, "f1", "Bram");
        assertEquals(0, r.injCount()); assertFalse(r.injured());
        r.setInjCount(2); r.setInjDays(4); r.setInjSeverity("SERIOUS"); r.setInjCare("STATION");
        r.setInjCareTown("t9"); r.setInjStation("p7");
        assertTrue(r.injured());
        NpcRecord back = NpcRecord.fromMap(r.toMap());
        assertEquals(2, back.injCount()); assertEquals(4, back.injDays());
        assertEquals("SERIOUS", back.injSeverity()); assertEquals("STATION", back.injCare());
        assertEquals("t9", back.injCareTown()); assertEquals("p7", back.injStation());
        var legacy = r.toMap();
        legacy.remove("inj-count"); legacy.remove("inj-days"); legacy.remove("inj-care");
        NpcRecord old = NpcRecord.fromMap(legacy);
        assertEquals(0, old.injCount()); assertFalse(old.injured(), "pre-§66 records read as never injured");
    }
}
