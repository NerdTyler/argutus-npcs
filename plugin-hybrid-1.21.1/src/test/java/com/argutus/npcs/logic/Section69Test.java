package com.argutus.npcs.logic;

import com.argutus.npcs.store.PropertyData;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.PopulationTiers.Tier;

/**
 * §69 (NPCs 1.5.34) — TOURISM LODGING: THE HOTEL AND THE B&B.
 * Tyler's order 2026-11-29 17:06 EST ("add a hotel and stuff and
 * bnbs — for tourism"); design of record HOTEL-DESIGN.md. Settled
 * answers adopted at build: Q1 — the B&B is a designated §52 unit
 * (a flag), NOT a template; Q2 — the planner queues at most one
 * hotel per town, players may designate more, capacities stack.
 * The pins: the hotel bill/footprint/TOWN gate/queue position, the
 * fixed fill order, +1 stay night only when lodged, the rate
 * carve-out clamped at planned spend (never additive), the
 * unlodged path's byte-identity, the operator rail incl. the new
 * CITIZEN case's eligibility facts, staffing/food closure, the
 * B&B designation rules, and the planner cap vs stacking.
 */
class Section69Test {

    private static List<String> templates(Tier tier, String gov, String doctrine) {
        return TownPlanner.buildQueue(tier, gov, doctrine, Set.of(), Map.of())
                .stream().map(TownPlanner.Project::template).toList();
    }

    private static LodgingMath.House house(LodgingMath.Kind kind, String id, int rooms, boolean open) {
        return new LodgingMath.House(kind, id, rooms, open);
    }

    // ------------------------------------------------------------ hotel bill / footprint / gate / queue (L2/L3)

    @Test void hotelBillIsTheBriefsNumbers() {
        var bill = BuildMaterials.bill("HOTEL", "fascist");
        assertEquals(Map.of("STONE_BRICKS", 160, "OAK_LOG", 55, "GLASS", 20, "RED_BED", 6), bill);
        assertEquals(241, BuildMaterials.totalBlocks(bill)); // §75: 6 real beds replace WOOL 16 (was 251)
        // The largest commercial build short of a §30 Great Project.
        assertTrue(241 > BuildMaterials.totalBlocks(BuildMaterials.bill("TOWN_HALL", "fascist")));
        assertTrue(241 > BuildMaterials.totalBlocks(BuildMaterials.bill("MARKET_HALL", "fascist")));
        // PRIMARY resolves per §19 government style like every template.
        assertEquals(160, BuildMaterials.bill("HOTEL", "theocracy").get("SANDSTONE"));
        assertEquals(241, BuildMaterials.totalBlocks(BuildMaterials.bill("HOTEL", "collective")));
    }

    @Test void hotelFootprintAndLayout() {
        assertArrayEquals(new int[]{13, 9, 5}, Templates.footprint("HOTEL"));
        assertEquals(455, Templates.blockCount("HOTEL", "fascist"), "≈460 layout blocks per the brief (≈3¾ h at 120/h)");
    }

    @Test void hotelGatedAtTown() {
        for (Tier tier : List.of(Tier.NONE, Tier.HAMLET))
            assertFalse(templates(tier, "republic", "").contains("HOTEL"), tier + " must not queue a hotel");
        for (Tier tier : List.of(Tier.TOWN, Tier.CITY))
            assertTrue(templates(tier, "republic", "").contains("HOTEL"), tier + " queues a hotel");
        assertTrue(TownPlanner.buildQueue(Tier.CITY, "anarchist", "", Set.of(), Map.of()).isEmpty(),
                "anarchist towns have no planner at all — a hotel there is designate-only");
    }

    @Test void hotelQueuePositionAfterHospitalBeforeMercantileHall() {
        var q = templates(Tier.CITY, "fascist", "mercantile");
        int hotel = q.indexOf("HOTEL");
        assertTrue(hotel > q.indexOf("HOSPITAL"), "the hotel follows the hospital");
        assertTrue(hotel < q.indexOf("MARKET_HALL"), "the hotel precedes the mercantile hall");
        // The §68 order holds around it: hospital → hotel → signature → seat → town hall.
        assertTrue(hotel < q.indexOf("MONUMENT") && hotel < q.indexOf("RULERS_SEAT") && hotel < q.indexOf("TOWN_HALL"));
        // Nothing a town NEEDS waits behind it: houses, tavern, warehouse, hospital all precede.
        assertTrue(hotel > q.indexOf("WAREHOUSE") && hotel > q.indexOf("TAVERN"));
    }

    @Test void asceticDoctrineDoesNotRemoveTheHotel() {
        // Named judgment call (brief L3): shelter for travellers is
        // hospitality, not indulgence — ascetic removes market + tavern only.
        var q = templates(Tier.TOWN, "republic", "ascetic");
        assertTrue(q.contains("HOTEL"));
        assertFalse(q.contains("TAVERN"));
        assertFalse(q.contains("MARKET_STALL"));
    }

    @Test void plannerQueuesAtMostOneHotel() {
        for (Tier tier : List.of(Tier.TOWN, Tier.CITY))
            assertEquals(1, templates(tier, "republic", "").stream().filter("HOTEL"::equals).count(),
                    tier + ": the planner emits at most one hotel (Q2 settled)");
    }

    @Test void hotelIsQueueInstitutionClassUnderShortRunway() {
        assertFalse(LodgingMath.directorMayStartHotel(true), "no Director hotel start under a short runway");
        assertTrue(LodgingMath.directorMayStartHotel(false));
    }

    // ------------------------------------------------------------ §52 investment: hotel yes, B&B no (L5)

    @Test void hotelCreatesNoUnitsAndIsNotAnInstitution() {
        // The hotel's §52 life is its POSITIONS (escrow into the queued
        // project), not units: unitsForTemplate stays 0, so completion
        // mints no §52 units and bedCapacityOf gains no term.
        assertEquals(0, PropertyMath.unitsForTemplate("HOTEL"));
        // (NpcManager.INSTITUTION_TEMPLATES is the refusal set; HOTEL's
        // absence from it is pinned by the SPEC §69 text + the invest
        // rails being template-generic — the pure layer pins the unit
        // side here.)
    }

    @Test void bnbTakesNoInvestmentBecauseItIsNotAProject() {
        // A B&B is a flag on a unit record — it is never a planner
        // template at any tier, so no queue, no escrow target and no
        // position can ever exist for it (Q1 settled: the unit route).
        for (Tier tier : Tier.values()) {
            assertFalse(templates(tier, "republic", "").contains("BNB"), tier + " queues no B&B");
            assertFalse(templates(tier, "fascist", "mercantile").contains("BNB"));
        }
        assertEquals(0, PropertyMath.unitsForTemplate("BNB"), "a B&B flag mints no units — the unit already stands");
    }

    // ------------------------------------------------------------ fill order & capacity (L1/L5)

    @Test void fillOrderIsHotelBeforeBnbStableWithinKinds() {
        var houses = List.of(
                house(LodgingMath.Kind.BNB, "bnb-1", 2, true),
                house(LodgingMath.Kind.HOTEL, "hotel-1", 8, true),
                house(LodgingMath.Kind.BNB, "bnb-2", 2, true),
                house(LodgingMath.Kind.HOTEL, "hotel-2", 8, true));
        var ordered = LodgingMath.fillOrder(houses);
        assertEquals(List.of("hotel-1", "hotel-2", "bnb-1", "bnb-2"),
                ordered.stream().map(LodgingMath.House::id).toList());
    }

    @Test void capacitiesStackAcrossDesignatedHotelsAndBnbs() {
        // Q2 settled: players may designate more hotels; capacity is a SUM.
        var houses = List.of(
                house(LodgingMath.Kind.HOTEL, "h1", 8, true),
                house(LodgingMath.Kind.HOTEL, "h2", 6, true),
                house(LodgingMath.Kind.BNB, "b1", 2, true),
                house(LodgingMath.Kind.BNB, "b2", 2, true));
        assertEquals(18, LodgingMath.capacity(houses));
    }

    @Test void capacityCountsOpenHousesOnly() {
        var houses = List.of(
                house(LodgingMath.Kind.HOTEL, "h1", 8, false),
                house(LodgingMath.Kind.BNB, "b1", 2, true));
        assertEquals(2, LodgingMath.capacity(houses), "a closed hotel's rooms hold nobody tonight");
    }

    @Test void assignmentFillsHotelFirstThenBnbsThenRefuses() {
        var houses = List.of(
                house(LodgingMath.Kind.BNB, "b1", 1, true),
                house(LodgingMath.Kind.HOTEL, "h1", 1, true));
        Map<String, Integer> occ = new HashMap<>();
        var first = LodgingMath.assign(houses, occ);
        assertEquals("h1", first.id(), "the grand house fills before the spare rooms");
        occ.put("h1", 1);
        var second = LodgingMath.assign(houses, occ);
        assertEquals("b1", second.id());
        occ.put("b1", 1);
        assertNull(LodgingMath.assign(houses, occ), "no free room = unlodged");
        // A closed house is skipped even with rooms free on paper.
        var closed = List.of(house(LodgingMath.Kind.HOTEL, "h9", 8, false),
                house(LodgingMath.Kind.BNB, "b9", 2, true));
        assertEquals("b9", LodgingMath.assign(closed, Map.of()).id());
    }

    // ------------------------------------------------------------ the carve-out (L1) — capture, never conjure

    @Test void chargeIsCarvedOutNeverAdded() {
        assertEquals(5.0, LodgingMath.charge(5, 15), 1e-9, "hotel rate carved from a full plan");
        assertEquals(4.0, LodgingMath.charge(4, 15), 1e-9, "B&B rate carved from a full plan");
        assertEquals(10.0, LodgingMath.remainder(15, LodgingMath.charge(5, 15)), 1e-9,
                "charge + remainder = the planned spend, exactly — the purse is debited once, for the §63 total");
        assertEquals(11.0, LodgingMath.remainder(15, LodgingMath.charge(4, 15)), 1e-9);
    }

    @Test void chargeClampsAtPlannedSpend() {
        assertEquals(3.0, LodgingMath.charge(5, 3), 1e-9, "a thin plan pays only what was planned");
        assertEquals(0.0, LodgingMath.remainder(3, LodgingMath.charge(5, 3)), 1e-9);
        assertEquals(0.0, LodgingMath.charge(5, 0), 1e-9);
        assertEquals(0.0, LodgingMath.charge(5, -2), 1e-9);
        // In a tavern town the plan is 22.5 (cap 15 × 1.5, shipped §66) —
        // lodging adds NO cap change: the charge is still just the rate.
        double tavernPlan = TourismMath.dailySpend(200, TavernMath.spendCap(15, 1.5, true), 0.25);
        assertEquals(22.5, tavernPlan, 1e-9);
        assertEquals(5.0, LodgingMath.charge(5, tavernPlan), 1e-9);
        assertEquals(17.5, LodgingMath.remainder(tavernPlan, 5), 1e-9);
    }

    @Test void unlodgedTripIsByteIdenticalToShipped63() {
        // The §63 plan itself is untouched by §69: same cap, same fraction.
        assertEquals(15.0, TourismMath.dailySpend(100, 15, 0.25), 1e-9);
        assertEquals(10.0, TourismMath.dailySpend(40, 15, 0.25), 1e-9);
        // Unlodged: no bonus, no charge — the stay and spend are §63's own.
        assertEquals(2, LodgingMath.lodgedStayDays(2, 1, false));
        assertEquals(1, LodgingMath.lodgedStayDays(1, 1, false));
    }

    @Test void lodgedStayGainsExactlyOneNight() {
        assertEquals(3, LodgingMath.lodgedStayDays(2, LodgingMath.STAY_BONUS_DAYS, true));
        assertEquals(2, LodgingMath.lodgedStayDays(1, LodgingMath.STAY_BONUS_DAYS, true));
        assertEquals(1, LodgingMath.STAY_BONUS_DAYS, "the settled bonus is +1 (lodging.stay-bonus-days default)");
    }

    @Test void ratesAreTheBriefsNumbers() {
        assertEquals(5.0, LodgingMath.HOTEL_RATE, 1e-9);
        assertEquals(4.0, LodgingMath.BNB_RATE, 1e-9);
        assertEquals(8, LodgingMath.HOTEL_ROOMS);
        assertEquals(2, LodgingMath.BNB_ROOMS);
        assertEquals(5.0, LodgingMath.rateFor(LodgingMath.Kind.HOTEL, 5, 4), 1e-9);
        assertEquals(4.0, LodgingMath.rateFor(LodgingMath.Kind.BNB, 5, 4), 1e-9);
    }

    // ------------------------------------------------------------ staffing & food closure (L4/L5)

    @Test void hotelOpenNeedsStaffAndStock() {
        assertTrue(LodgingMath.hotelOpen(true, true, 4, 4));
        assertFalse(LodgingMath.hotelOpen(true, false, 99, 4), "no innkeeper (SHOPKEEPER) = closed, however stocked");
        assertFalse(LodgingMath.hotelOpen(true, true, 3, 4), "a chest short of the day's draw closes the hotel to NEW assignments");
        assertFalse(LodgingMath.hotelOpen(true, true, -1, 4), "an unreadable chest is unknown, not stocked — no guests that night");
        assertFalse(LodgingMath.hotelOpen(false, true, 99, 4), "lodging disabled = closed");
        assertTrue(LodgingMath.staffPresent(true));
        assertFalse(LodgingMath.staffPresent(false));
    }

    @Test void bnbOpenFollowsTheHouseholder() {
        // Citizen B&B: householder ACTIVE, uninjured, home, and the chest stocked.
        assertTrue(LodgingMath.bnbOpen(true, true, true, true, false, false, 1, 1));
        assertFalse(LodgingMath.bnbOpen(true, true, true, false, false, false, 1, 1), "householder not ACTIVE = closed");
        assertFalse(LodgingMath.bnbOpen(true, true, true, true, true, false, 1, 1), "an injured householder keeps no B&B");
        assertFalse(LodgingMath.bnbOpen(true, true, true, true, false, true, 1, 1), "a householder on the road takes no guests");
        assertFalse(LodgingMath.bnbOpen(true, true, true, true, false, false, 0, 1), "dry chest = no guests that night");
        // Player B&B: open while flagged (a player's comings and goings are not simulated).
        assertTrue(LodgingMath.bnbOpen(true, true, false, false, false, false, 5, 1));
        assertFalse(LodgingMath.bnbOpen(true, false, false, false, false, false, 5, 1), "unflagged = not a B&B at all");
    }

    @Test void designatedHotelRoomsClampToTheBand() {
        assertEquals(4, LodgingMath.designatedHotelRooms(2), "min 4 (the §66 designated-capacity pattern)");
        assertEquals(8, LodgingMath.designatedHotelRooms(8));
        assertEquals(12, LodgingMath.designatedHotelRooms(30), "cap 12");
        assertEquals(8, LodgingMath.builtHotelRooms(8));
    }

    @Test void hotelDesignationNeedsFourGuestBeds() {
        assertNull(BuildingValidator.designationUnitsError("HOTEL", Map.of("beds", 4)));
        assertNotNull(BuildingValidator.designationUnitsError("HOTEL", Map.of("beds", 3)));
        assertEquals(9, BuildingValidator.capacityFrom("HOTEL", Map.of("beds", 9)),
                "a designated hotel's capacity is its counted beds, like a designated hospital's");
    }

    // ------------------------------------------------------------ B&B designation rules (L4, Q1 settled)

    @Test void bnbFlagOwnershipRules() {
        assertNull(LodgingMath.bnbFlagError("PLAYER", "p1", "", false), "a player-owned unit may be a B&B, no tenancy condition");
        assertNull(LodgingMath.bnbFlagError("PLAYER", "p1", "someone-else", false));
        assertNull(LodgingMath.bnbFlagError("CITIZEN", "c1", "c1", false),
                "a citizen B&B's householder is its owner-tenant");
        assertNotNull(LodgingMath.bnbFlagError("CITIZEN", "c1", "c2", false),
                "a citizen-owned unit tenanted by someone else is a rental, not a B&B");
        assertNotNull(LodgingMath.bnbFlagError("CITIZEN", "c1", "", false),
                "an untenanted citizen unit has no householder in residence");
        assertNotNull(LodgingMath.bnbFlagError("TOWN", "", "", false),
                "a TOWN-owned unit cannot be a B&B — the town's scale is the hotel");
        assertNotNull(LodgingMath.bnbFlagError("CITIZEN", "c1", "c1", true),
                "the ruler's reserved unit is never a B&B");
        assertTrue(LodgingMath.bnbEligible("PLAYER", "p1", "", false));
        assertFalse(LodgingMath.bnbEligible("TOWN", "", "", false));
    }

    @Test void bnbFlagRoundTripsOnTheUnitRecord() {
        Map<String, Object> unit = new LinkedHashMap<>();
        assertFalse(PropertyData.isBnb(unit), "absent key = not a B&B (the §52 absent-safe pattern)");
        PropertyData.setBnb(unit, true);
        assertTrue(PropertyData.isBnb(unit));
        PropertyData.addBnbGuestNight(unit);
        PropertyData.addBnbGuestNight(unit);
        assertEquals(2, PropertyData.bnbGuestNights(unit));
        PropertyData.setBnb(unit, false);
        assertFalse(PropertyData.isBnb(unit));
        assertFalse(unit.containsKey("bnb"), "unflagging removes the key — the record returns to its pre-§69 shape");
    }

    // ------------------------------------------------------------ the draw (L6)

    @Test void hotelDrawWeightAndHeadlineOrder() {
        assertEquals(2, TourismMath.Draw.HOTEL.weight, "the MARKET/TAVERN/SEAT class, below CAPITAL (3)");
        assertEquals("the hotel", TourismMath.Draw.HOTEL.noun());
        var hotelOnly = new TourismMath.DestFacts("t1", false, false, false,
                false, false, false, false, false, false, false, false, false, "", true);
        assertEquals(2, hotelOnly.weight());
        assertEquals(TourismMath.Draw.HOTEL, hotelOnly.headlineDraw());
        assertTrue(hotelOnly.eligible());
        // Headline order among the weight-2 peers: TAVERN before HOTEL, HOTEL before CITY.
        var tavernHotel = new TourismMath.DestFacts("t2", false, false, false,
                false, false, false, false, false, false, false, true, false, "", true);
        assertEquals(TourismMath.Draw.TAVERN, tavernHotel.headlineDraw());
        var hotelCity = new TourismMath.DestFacts("t3", false, false, false,
                false, false, false, false, false, true, false, false, false, "", true);
        assertEquals(TourismMath.Draw.HOTEL, hotelCity.headlineDraw());
        // SEAT (2) and HOTEL (2) are peers and coexist — weights sum, neither moves.
        var seatHotel = new TourismMath.DestFacts("t4", false, false, false,
                false, false, false, false, false, false, false, false, true, "Mayor's Residence", true);
        assertEquals(4, seatHotel.weight());
        // No existing §63 weight moved.
        assertEquals(4, TourismMath.Draw.GREAT_PROJECT.weight);
        assertEquals(3, TourismMath.Draw.CAPITAL.weight);
        assertEquals(2, TourismMath.Draw.SEAT.weight);
        assertEquals(2, TourismMath.Draw.TAVERN.weight);
    }

    @Test void bnbDrawsNothing() {
        // Named decision (L6): one household's spare rooms pull nobody —
        // there is no BNB draw in the table at all.
        for (TourismMath.Draw d : TourismMath.Draw.values())
            assertFalse(d.name().contains("BNB"), "no B&B draw exists");
    }

    // ------------------------------------------------------------ villages (L6)

    @Test void villageLodgingIsSpareBedsCappedAtFour() {
        assertEquals(4, LodgingMath.villageSpareBeds(12, 3), "capped at 4 however grand the village");
        assertEquals(2, LodgingMath.villageSpareBeds(5, 3));
        assertEquals(0, LodgingMath.villageSpareBeds(3, 3), "no spare beds, no lodging");
        assertEquals(0, LodgingMath.villageSpareBeds(2, 5));
        assertEquals(4, LodgingMath.VILLAGE_SPARE_BED_CAP);
    }

    // ------------------------------------------------------------ §65 reconciliation (§5 of the brief)

    @Test void lodgingMovesNoLedgerNumber() {
        // The good-day ledger is SustainabilityMath's, pinned in its own
        // suite; §69's claim is arithmetic: a lodged day spends the SAME
        // total as an unlodged day (charge + remainder = plan), so the
        // tourism line inside the ledger is the same 5, differently routed.
        for (double plan : new double[]{15.0, 22.5, 10.0, 3.0}) {
            double charge = LodgingMath.charge(LodgingMath.HOTEL_RATE, plan);
            assertEquals(plan, charge + LodgingMath.remainder(plan, charge), 1e-9,
                    "plan " + plan + ": carve-out + remainder reconstruct the plan exactly");
        }
    }
}
