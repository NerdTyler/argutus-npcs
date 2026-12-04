package com.argutus.npcs.logic;

import com.argutus.npcs.store.PropertyData;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.PopulationTiers.Tier;

/**
 * §68 (NPCs 1.5.34) — DENSE HOUSING AND THE RULER'S SEAT.
 * Tyler's orders 2026-11-29 16:47–17:01 EST ("add an apartment block
 * as an eventual upgrade" + "a mayors mansion" + "office included" +
 * "or governor or whatever faction type" + the 17:01 residence
 * amendment and answered questions); design of record
 * APARTMENT-MANSION-DESIGN.md. The pins: template bills/footprints,
 * the TOWN gates, the planner density rule, the upgrade spare-bed
 * guard + bed arithmetic, one-seat-per-town, the reserved unit
 * (never listed/sold/rented — its flag + creation shape), and
 * SeatNames for all 11 governments incl. the anarchist exception.
 */
class Section68Test {

    private static List<String> templates(Tier tier, String gov, int citizens, int housed) {
        return TownPlanner.buildQueue(tier, gov, "", Set.of(), Map.of(), citizens, housed)
                .stream().map(TownPlanner.Project::template).toList();
    }

    // ------------------------------------------------------------ bills & footprints (A1–A3, S3)

    @Test void apartmentBillIsTheBriefsNumbers() {
        var bill = BuildMaterials.bill("APARTMENT_BLOCK", "fascist");
        assertEquals(Map.of("STONE_BRICKS", 120, "OAK_LOG", 45, "GLASS", 12, "RED_BED", 4), bill);
        assertEquals(181, BuildMaterials.totalBlocks(bill)); // §75: 4 real beds replace WOOL 12 (was 189)
        // PRIMARY resolves through the government style like every template (S8):
        // theocracy bills sandstone; collective's primary IS oak log, so the
        // PRIMARY line merges into the log line (120 + 45) and the total holds.
        assertEquals(120, BuildMaterials.bill("APARTMENT_BLOCK", "theocracy").get("SANDSTONE"));
        var collective = BuildMaterials.bill("APARTMENT_BLOCK", "collective");
        assertEquals(165, collective.get("OAK_LOG"));
        assertEquals(181, BuildMaterials.totalBlocks(collective));
    }

    @Test void seatBillIsTheBriefsNumbers() {
        var bill = BuildMaterials.bill("RULERS_SEAT", "republic");
        assertEquals(Map.of("BRICKS", 150, "OAK_LOG", 45, "GLASS", 16, "RED_BED", 2), bill);
        assertEquals(213, BuildMaterials.totalBlocks(bill)); // §75: 2 real beds replace WOOL 8 (was 219)
        // Deliberately at signature scale: above TOWN_HALL (210), beside the signatures (212).
        assertTrue(BuildMaterials.totalBlocks(bill) > BuildMaterials.totalBlocks(BuildMaterials.bill("TOWN_HALL", "republic")));
    }

    @Test void footprintsAndLayoutSizes() {
        assertArrayEquals(new int[]{11, 9, 5}, Templates.footprint("APARTMENT_BLOCK"));
        assertArrayEquals(new int[]{9, 7, 4}, Templates.footprint("RULERS_SEAT"));
        // ≈390 / ≈245 layout blocks per the brief (120 blocks/hour ⇒ ≈3¼ h / ≈2 h builds).
        assertEquals(393, Templates.blockCount("APARTMENT_BLOCK", "fascist"));
        assertEquals(247, Templates.blockCount("RULERS_SEAT", "republic"));
    }

    @Test void unitCounts() {
        assertEquals(6, PropertyMath.unitsForTemplate("APARTMENT_BLOCK"));
        assertEquals(1, PropertyMath.unitsForTemplate("RULERS_SEAT"));
        assertEquals(2, PropertyMath.unitsForTemplate("CITIZEN_HOUSE"), "the house's count does not move");
    }

    // ------------------------------------------------------------ tier gates (A3, S2, A7)

    @Test void neitherTemplateBelowTown() {
        for (Tier tier : List.of(Tier.NONE, Tier.HAMLET)) {
            var names = templates(tier, "republic", 0, 0);
            assertFalse(names.contains("APARTMENT_BLOCK"), tier + " must not queue apartments");
            assertFalse(names.contains("RULERS_SEAT"), tier + " must not queue the seat");
        }
        // HAMLET with a huge threaded deficit still draws only houses (the gate is the tier, not the deficit).
        var hamlet = templates(Tier.HAMLET, "republic", 30, 0);
        assertFalse(hamlet.contains("APARTMENT_BLOCK"));
        assertEquals(2, hamlet.stream().filter("CITIZEN_HOUSE"::equals).count());
    }

    @Test void bootstrapIsByteIdentical() {
        // A7: the §62 NONE queue gains nothing — houses for the unhoused, only houses.
        var q = TownPlanner.buildQueue(Tier.NONE, "fascist", "", Set.of(), Map.of(), 9, 0);
        assertEquals(5, q.size());
        for (var p : q) assertEquals("CITIZEN_HOUSE", p.template());
    }

    @Test void seatQueuedOnceAtTownAndCityInTheCivicTail() {
        for (Tier tier : List.of(Tier.TOWN, Tier.CITY)) {
            var names = templates(tier, "fascist", 0, 0);
            assertEquals(1, names.stream().filter("RULERS_SEAT"::equals).count(), tier + " queues exactly one seat");
            int seat = names.indexOf("RULERS_SEAT");
            int signature = names.indexOf("MONUMENT"); // fascist signature
            assertTrue(signature >= 0 && seat > signature, "the seat follows the signature building");
            // Prestige never outranks needs: beds, warehouse and hospital all precede it.
            assertTrue(seat > names.indexOf("WAREHOUSE") && seat > names.indexOf("HOSPITAL"));
        }
        var city = templates(Tier.CITY, "fascist", 0, 0);
        assertTrue(city.indexOf("RULERS_SEAT") < city.indexOf("TOWN_HALL"), "the seat precedes TOWN_HALL");
    }

    @Test void anarchistNeverQueuesEither() {
        assertTrue(TownPlanner.buildQueue(Tier.CITY, "anarchist", "", Set.of(), Map.of(), 40, 0).isEmpty());
    }

    // ------------------------------------------------------------ the density rule (A4a)

    @Test void deficitOfFourOrMoreDrawsOneApartment() {
        var names = templates(Tier.TOWN, "republic", 10, 0); // deficit 10
        assertEquals(1, names.stream().filter("APARTMENT_BLOCK"::equals).count());
        assertEquals(2, names.stream().filter("CITIZEN_HOUSE"::equals).count(),
                "one apartment replaces two of the TOWN queue's four houses");
        assertEquals("APARTMENT_BLOCK", names.get(0), "the apartment heads the housing segment");
        var city = templates(Tier.CITY, "republic", 30, 0);
        assertEquals(1, city.stream().filter("APARTMENT_BLOCK"::equals).count(), "one per queue, never two");
        assertEquals(6, city.stream().filter("CITIZEN_HOUSE"::equals).count());
    }

    @Test void smallDeficitsStillDrawHouses() {
        assertEquals(0, templates(Tier.TOWN, "republic", 10, 7).stream().filter("APARTMENT_BLOCK"::equals).count(),
                "deficit 3 < 4 draws houses");
        assertEquals(4, templates(Tier.TOWN, "republic", 10, 7).stream().filter("CITIZEN_HOUSE"::equals).count());
        // The boundary itself: deficit exactly 4 draws the apartment.
        assertEquals(1, templates(Tier.TOWN, "republic", 10, 6).stream().filter("APARTMENT_BLOCK"::equals).count());
        // Unthreaded calls (0/0) keep the pre-§68 queue exactly.
        assertEquals(0, templates(Tier.TOWN, "republic", 0, 0).stream().filter("APARTMENT_BLOCK"::equals).count());
        assertTrue(SeatMath.apartmentForDeficit(4) && !SeatMath.apartmentForDeficit(3));
        assertEquals(4, SeatMath.housingDeficit(10, 6));
        assertEquals(0, SeatMath.housingDeficit(3, 9));
    }

    // ------------------------------------------------------------ the in-place upgrade (A4b)

    @Test void upgradeBedArithmetic() {
        assertEquals(8, SeatMath.bedsDuringUpgrade(10), "the dip is the house's 2 beds");
        assertEquals(14, SeatMath.bedsAfterUpgrade(10), "−2 +6 = net +4 at completion");
        assertEquals(0, SeatMath.bedsDuringUpgrade(1), "capacity never goes negative on paper");
    }

    @Test void directorUpgradesOnlyWhenSpareBedsCoverTheDip() {
        assertTrue(SeatMath.directorUpgradeAllowed(10, 8), "10 − 2 = 8 still houses 8");
        assertTrue(SeatMath.directorUpgradeAllowed(10, 7));
        assertFalse(SeatMath.directorUpgradeAllowed(9, 8), "9 − 2 = 7 leaves one citizen unbedded — no auto-upgrade");
        assertFalse(SeatMath.directorUpgradeAllowed(2, 1));
        assertTrue(SeatMath.directorUpgradeAllowed(2, 0), "an empty town's spare capacity covers the dip");
    }

    // ------------------------------------------------------------ one seat per town (S1)

    private static Map<String, Object> project(String template, String state, String townId) {
        return project(template, state, townId, null);
    }

    private static Map<String, Object> project(String template, String state, String townId, String factionId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("template", template);
        p.put("state", state);
        if (townId != null) p.put("town-id", townId);
        if (factionId != null) p.put("faction-id", factionId);
        return p;
    }

    @Test void seatStandingScopes() {
        var stamped = List.of(project("RULERS_SEAT", "COMPLETE", "t1"));
        assertTrue(SeatMath.seatStanding(stamped, "t1", "f1", false));
        assertFalse(SeatMath.seatStanding(stamped, "t2", "f1", false), "another town's seat is not this town's");
        assertFalse(SeatMath.seatStanding(stamped, "cap1", "f1", true), "a seat stamped with another town's id is not the capital's");
        var active = List.of(project("RULERS_SEAT", "ACTIVE", "t1"));
        assertTrue(SeatMath.seatStanding(active, "t1", "f1", false), "an ACTIVE seat also blocks a second");
        var cancelled = List.of(project("RULERS_SEAT", "CANCELLED", "t1"));
        assertFalse(SeatMath.seatStanding(cancelled, "t1", "f1", false), "a cancelled seat blocks nothing");
        // CORRECTED PIN (Wave 1 audit fix L3): the shipped pin asserted an unstamped
        // seat counts for ANY capital-scope query (seatStanding(unstamped, null, true)
        // and (…, "cap1", true) with no faction identity at all). That global scope was
        // the bug: the verdict now keys an unstamped (designated / pre-§36) seat to its
        // OWN faction's capital only — a capital town's id IS its faction id (§36).
        var unstamped = List.of(project("RULERS_SEAT", "COMPLETE", null, "f1"));
        assertTrue(SeatMath.seatStanding(unstamped, "f1", "f1", true), "an unstamped (designated) seat is its own faction's capital's");
        assertFalse(SeatMath.seatStanding(unstamped, "f2", "f2", true), "…never another faction's capital");
        assertFalse(SeatMath.seatStanding(unstamped, "t2", "f1", false), "…and no subject town's");
        assertFalse(SeatMath.seatStanding(List.of(project("CITIZEN_HOUSE", "COMPLETE", "t1")), "t1", "f1", false));
        assertFalse(SeatMath.seatStanding(List.of(), "t1", "f1", false));
    }

    // ------------------------------------------------------------ one seat per town, per faction (S1, audit fix L3)

    @Test void twoFactionsCanEachDesignateASeat() {
        // Faction A has designated a seat (unstamped, COMPLETE, faction-stamped).
        // Faction B's designation verdict — judged at B's OWN capital — must not see it.
        var aDesignated = List.of(project("RULERS_SEAT", "COMPLETE", null, "fa"));
        assertFalse(SeatMath.seatStanding(aDesignated, "fb", "fb", true),
                "faction A's designated seat must not block faction B from designating its own");
        // …while A's own capital verdict still sees it: A cannot designate twice.
        assertTrue(SeatMath.seatStanding(aDesignated, "fa", "fa", true));
        // Once B designates too, each capital sees exactly its own seat standing.
        var both = List.of(project("RULERS_SEAT", "COMPLETE", null, "fa"),
                           project("RULERS_SEAT", "COMPLETE", null, "fb"));
        assertTrue(SeatMath.seatStanding(both, "fa", "fa", true));
        assertTrue(SeatMath.seatStanding(both, "fb", "fb", true));
    }

    @Test void oneTownCannotGainASecondSeatViaThePlannerPath() {
        // A town with a stamped (Director/planner-built) seat refuses a second start.
        var stamped = List.of(project("RULERS_SEAT", "ACTIVE", "t1", "fa"));
        assertTrue(SeatMath.seatStanding(stamped, "t1", "fa", false));
        // A DESIGNATED seat at the capital blocks the planner/Director path at that
        // same capital — the flavours block each other, not just themselves.
        var designated = List.of(project("RULERS_SEAT", "COMPLETE", null, "fa"));
        assertTrue(SeatMath.seatStanding(designated, "fa", "fa", true),
                "a designated seat blocks the Director start at the same capital");
        // A subject town of the same faction is a DIFFERENT town: its own seat is fine.
        assertFalse(SeatMath.seatStanding(designated, "t9", "fa", false),
                "one seat per TOWN — the capital's seat is not the subject town's");
    }

    @Test void oneTownCannotGainASecondSeatViaDesignation() {
        // The designation verdict is the designating faction's capital verdict.
        // A capital already holding a BUILT seat (stamped with the capital's own
        // id — a capital town's id is its faction id) refuses a designation.
        var builtAtCapital = List.of(project("RULERS_SEAT", "COMPLETE", "fa", "fa"));
        assertTrue(SeatMath.seatStanding(builtAtCapital, "fa", "fa", true),
                "a built seat at the capital blocks designation of a second there");
        // …and a capital holding a designated seat refuses a second designation.
        var designated = List.of(project("RULERS_SEAT", "COMPLETE", null, "fa"));
        assertTrue(SeatMath.seatStanding(designated, "fa", "fa", true));
    }

    @Test void directorSeatStartGate() {
        assertTrue(SeatMath.directorMayStartSeat(false, false));
        assertFalse(SeatMath.directorMayStartSeat(true, false), "one per town");
        assertFalse(SeatMath.directorMayStartSeat(false, true), "QUEUE_INSTITUTION-class: no Director start under a short runway");
        assertFalse(SeatMath.directorMayStartSeat(true, true));
    }

    // ------------------------------------------------------------ the reserved unit (S4)

    private static Map<String, Object> seatProject(String gov) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", "seat-1");
        p.put("template", "RULERS_SEAT");
        p.put("town-id", "t1");
        p.put("faction-id", "f1");
        p.put("gov", gov);
        return p;
    }

    @Test void seatCompletionMintsOneReservedUnit() {
        List<Map<String, Object>> units = new ArrayList<>();
        assertEquals(1, PropertyData.createUnits(units, seatProject("fascist")));
        assertEquals(1, units.size());
        assertTrue(PropertyData.isReserved(units.get(0)), "the ruler's unit carries the reserved flag");
        assertEquals("", String.valueOf(units.get(0).getOrDefault("tenant", "")), "it starts untenanted — the seat pass seats the mayor");
        assertNull(PropertyData.listedPrice(units.get(0)), "it is born unlisted and the listings pass keeps it so");
        // Idempotent, like every createUnits call (completion + backfill may both call).
        assertEquals(0, PropertyData.createUnits(units, seatProject("fascist")));
        assertEquals(1, units.size());
    }

    @Test void anarchistCommonsHouseReservesNothing() {
        List<Map<String, Object>> units = new ArrayList<>();
        assertEquals(1, PropertyData.createUnits(units, seatProject("anarchist")));
        assertFalse(PropertyData.isReserved(units.get(0)),
                "Tyler 17:01: anarchists are anarchists — no ruler, no reserved residence");
    }

    @Test void apartmentCompletionMintsSixOrdinaryUnits() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", "apt-1"); p.put("template", "APARTMENT_BLOCK");
        p.put("town-id", "t1"); p.put("faction-id", "f1"); p.put("gov", "republic");
        List<Map<String, Object>> units = new ArrayList<>();
        assertEquals(6, PropertyData.createUnits(units, p));
        for (var u : units) assertFalse(PropertyData.isReserved(u), "apartment units are ordinary §52 units");
        // Per-unit appraisal divides by the unit count on the shipped formula (A5) — no new math.
        double perUnit = PropertyMath.appraisal(Map.of("BRICKS", 189), Map.of("BRICKS", 2.0), 6);
        assertEquals(63.0, perUnit, 1e-9);
    }

    // ------------------------------------------------------------ SeatNames (S7) — all 11 governments

    @Test void seatNamesForAllElevenGovernments() {
        Map<String, String[]> table = Map.ofEntries(
                Map.entry("republic", new String[]{"Mayor's Residence", "Mayor's Office"}),
                Map.entry("fascist", new String[]{"Governor's Residence", "Governor's Office"}),
                Map.entry("monarchy", new String[]{"Monarch's Manor", "Royal Office"}),
                Map.entry("theocracy", new String[]{"High Priest's Residence", "Consistory"}),
                Map.entry("collective", new String[]{"Coordinator's Quarters", "Communal Office"}),
                Map.entry("oligarchy", new String[]{"Magistrate's Residence", "Magistrate's Office"}),
                Map.entry("anarchist", new String[]{"Commons House", "Commons Desk"}),
                Map.entry("warband", new String[]{"Chieftain's Hall-House", "War Table"}),
                Map.entry("junta", new String[]{"Commander's Headquarters-Residence", "Command Office"}),
                Map.entry("feudal", new String[]{"Lord's Hall", "Estate Office"}),
                Map.entry("technocracy", new String[]{"Administrator's Residence", "Administrative Office"}));
        assertEquals(11, table.size());
        for (var e : table.entrySet()) {
            assertEquals(e.getValue()[0], SeatNames.seatName(e.getKey()), e.getKey() + " seat name");
            assertEquals(e.getValue()[1], SeatNames.officeName(e.getKey()), e.getKey() + " office name");
        }
        // Case-insensitive, and an unknown government falls back to the republic row (styleFor's rule).
        assertEquals("Governor's Residence", SeatNames.seatName("Fascist"));
        assertEquals("Mayor's Residence", SeatNames.seatName("something-else"));
        assertEquals("Mayor's Office", SeatNames.officeName(null));
    }

    @Test void reservedUnitExistsForEveryGovernmentButAnarchist() {
        for (String gov : List.of("republic", "fascist", "monarchy", "theocracy", "collective",
                "oligarchy", "warband", "junta", "feudal", "technocracy"))
            assertTrue(SeatNames.hasReservedUnit(gov), gov + " reserves its seat unit");
        assertFalse(SeatNames.hasReservedUnit("anarchist"));
        assertFalse(SeatNames.hasReservedUnit("Anarchist"));
    }

    @Test void residentLinesFollowTheMayorRail() {
        assertTrue(SeatMath.residentLine("NPC", "Ada", "fascist").contains("Ada"));
        assertTrue(SeatMath.residentLine("PLAYER", "Tyler", "republic").contains("Tyler"));
        assertTrue(SeatMath.residentLine("LEADER", "", "monarchy").contains("faction ruler"));
        assertTrue(SeatMath.residentLine("NONE", "", "republic").contains("reserved"));
        // The collective's resident is its sitting coordinator — the NPC branch of the same rail.
        assertTrue(SeatMath.residentLine("NPC", "Rho", "collective").contains("Rho"));
        // Anarchist: the line itself says there is no reserved residence.
        assertTrue(SeatMath.residentLine("NONE", "", "anarchist").contains("no reserved residence"));
    }

    // ------------------------------------------------------------ designation truth (S9)

    @Test void designationUnitCounts() {
        assertNull(BuildingValidator.designationUnitsError("APARTMENT_BLOCK", Map.of("beds", 6)));
        assertNotNull(BuildingValidator.designationUnitsError("APARTMENT_BLOCK", Map.of("beds", 5)),
                "an apartment designation must hold the 6 units its template promises");
        assertNull(BuildingValidator.designationUnitsError("RULERS_SEAT", Map.of("beds", 1)));
        assertNotNull(BuildingValidator.designationUnitsError("RULERS_SEAT", Map.of("beds", 0)),
                "the seat needs a bed in its residence wing");
        assertNull(BuildingValidator.designationUnitsError("CITIZEN_HOUSE", Map.of("beds", 0)),
                "other types carry no unit-count condition");
        assertEquals(Set.of("desk"), BuildingValidator.requiredPoints("RULERS_SEAT"),
                "the seat's office is a desk point — the validator's existing vocabulary");
        assertEquals(6, BuildingValidator.capacityFrom("APARTMENT_BLOCK", Map.of("beds", 6)));
    }

    // ------------------------------------------------------------ tourism draw (S6.1)

    @Test void seatDrawWeightAndHeadline() {
        assertEquals(2, TourismMath.Draw.SEAT.weight, "the MARKET/TAVERN class, below CAPITAL (3)");
        var seatOnly = new TourismMath.DestFacts("t1", false, false, false,
                false, false, false, false, false, false, false, false, true, "Governor's Residence");
        assertEquals(2, seatOnly.weight());
        assertEquals(TourismMath.Draw.SEAT, seatOnly.headlineDraw());
        assertEquals("Governor's Residence", seatOnly.headlineNoun(),
                "a tourist talks about the derived seat name, never 'the ruler's seat'");
        assertTrue(seatOnly.eligible());
        // CAPITAL keeps the headline over SEAT (the seat adds weight; it does not steal the headline).
        var capitalSeat = new TourismMath.DestFacts("t2", false, false, false,
                true, false, false, false, false, false, false, false, true, "Mayor's Residence");
        assertEquals(TourismMath.Draw.CAPITAL.weight + TourismMath.Draw.SEAT.weight, capitalSeat.weight());
        assertEquals(TourismMath.Draw.CAPITAL, capitalSeat.headlineDraw());
        // The pre-§68 constructor shape still compiles the old facts with no seat.
        var old = new TourismMath.DestFacts("t3", false, false, false,
                false, false, false, false, true, false, false, false);
        assertEquals(TourismMath.Draw.MARKET.weight, old.weight());
    }

    // ------------------------------------------------------------ §65 agreement (A6)

    @Test void seatAndApartmentAddNoOperatingLines() {
        // The good-day reference ledger is SustainabilityMath's, pinned in its
        // own suite; §68's claim is narrower and is pinned here at the seams
        // the buildings touch: the seat's unit is zero-rent by construction
        // (reserved ⇒ rent pass skips it, listings never price it) and an
        // apartment's rent is per tenanted UNIT, so density cannot inflate
        // the ledger — 20 tenanted units pay the same in houses or blocks.
        assertEquals(PropertyMath.unitsForTemplate("CITIZEN_HOUSE") * 10,
                PropertyMath.unitsForTemplate("APARTMENT_BLOCK") * 3 + PropertyMath.unitsForTemplate("CITIZEN_HOUSE") * 1,
                "20 units are 20 units however they are stacked (10 houses = 3 blocks + 1 house + …)");
    }
}
