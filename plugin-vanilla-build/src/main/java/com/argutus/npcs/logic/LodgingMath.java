package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;

/**
 * §69 (NPCs 1.5.34) — TOURISM LODGING: the hotel and the B&B.
 * Tyler's order, main chat, 2026-11-29 17:06 EST: "I guess also
 * add a hotel and stuff and bnbs — for tourism." Design of record:
 * HOTEL-DESIGN.md; settled answers adopted at build: Q1 — the B&B
 * is a DESIGNATED §52 unit (a flag on the unit record), NOT a
 * project template; Q2 — the planner queues AT MOST ONE hotel per
 * town, players may designate more, and capacities stack.
 *
 * Lodging is CAPTURE, not conjuring: on the §63 rails a tourist is
 * assigned a lodging house at arrival (hotel first, then B&Bs —
 * the fixed fill order), the room is held for the whole stay, a
 * lodged tourist gains +1 stay night, and each stay day the nightly
 * rate is CARVED OUT of the planned §63 spend (never added on top)
 * and paid to the house's operator on the §66 rail. No free room =
 * unlodged = byte-identical to shipped §63. Pure logic: the runtime
 * (TourismManager / HealingManager) gathers facts; this class
 * judges them, so every rule pins in tests without a server.
 */
public final class LodgingMath {
    private LodgingMath() {}

    /** Defaults of the config `lodging:` section (SPEC §69.7) — the runtime reads config; tests pin these. */
    public static final int HOTEL_ROOMS = 8;
    public static final int BNB_ROOMS = 2;
    public static final double HOTEL_RATE = 5.0;
    public static final double BNB_RATE = 4.0;
    public static final int HOTEL_FOOD_PER_DAY = 4;
    public static final int BNB_FOOD_PER_DAY = 1;
    public static final int STAY_BONUS_DAYS = 1;
    /** A designated hotel's counted beds clamp into this band for rooms (the §66 designated-capacity pattern). */
    public static final int DESIGNATED_HOTEL_MIN_ROOMS = 4;
    public static final int DESIGNATED_HOTEL_MAX_ROOMS = 12;
    /** §64 census: a village's lodging is its spare beds, capped here — a spare room a villager actually keeps. */
    public static final int VILLAGE_SPARE_BED_CAP = 4;

    public enum Kind { HOTEL, BNB }

    /**
     * One lodging house for one night: its kind, its id (a HOTEL
     * project id, or a B&B §52 unit id), its guest rooms, and
     * whether it is OPEN tonight (staffed + stocked, per L4/L5).
     * Operator identity is a runtime fact read off the §52 books;
     * the pure layer needs only kind/id/rooms/open.
     */
    public record House(Kind kind, String id, int rooms, boolean open) {
        public int freeRooms(int occupied) { return open ? Math.max(0, rooms - Math.max(0, occupied)) : 0; }
    }

    // ------------------------------------------------------------ capacity & fill order (L1/L2)

    /** Tonight's capacity of a town: the rooms of its OPEN houses only — a closed house holds nobody. */
    public static int capacity(List<House> houses) {
        int n = 0;
        if (houses != null) for (House h : houses) if (h.open()) n += Math.max(0, h.rooms());
        return n;
    }

    /**
     * The fixed fill order (L5): hotels first — the commercial house
     * fills before the spare rooms — then B&Bs, each group keeping
     * its incoming order (project order for hotels, unit-registry
     * order for B&Bs). Fixed and testable, never a roll.
     */
    public static List<House> fillOrder(List<House> houses) {
        List<House> out = new ArrayList<>();
        if (houses == null) return out;
        for (House h : houses) if (h.kind() == Kind.HOTEL) out.add(h);
        for (House h : houses) if (h.kind() == Kind.BNB) out.add(h);
        return List.copyOf(out);
    }

    /**
     * Assign an arriving tourist a house: the first house in fill
     * order with a free room tonight. {@code occupied} maps house
     * id → rooms already held (rooms are held for whole stays, so
     * occupancy is just the count of lodged STAY records per house).
     * Null = no free room = the tourist is UNLODGED and their trip
     * is byte-identical to shipped §63.
     */
    public static House assign(List<House> houses, java.util.Map<String, Integer> occupied) {
        for (House h : fillOrder(houses)) {
            int occ = occupied == null ? 0 : occupied.getOrDefault(h.id(), 0);
            if (h.freeRooms(occ) > 0) return h;
        }
        return null;
    }

    // ------------------------------------------------------------ the carve-out (L1)

    /**
     * The nightly lodging charge: the house's rate CARVED OUT of
     * the day's planned §63 spend — min(rate, planned), never added
     * on top, never more than the plan, never negative. The purse is
     * debited once, for the same total as shipped §63; lodging only
     * changes who captures this share.
     */
    public static double charge(double nightlyRate, double plannedSpend) {
        if (plannedSpend <= 0) return 0;
        return round2(Math.min(Math.max(0, nightlyRate), plannedSpend));
    }

    /** What of the planned spend remains for today's ordinary routing after the carve-out. */
    public static double remainder(double plannedSpend, double charge) {
        return round2(Math.max(0, plannedSpend - Math.max(0, charge)));
    }

    /** The nightly rate of a house kind. */
    public static double rateFor(Kind kind, double hotelRate, double bnbRate) {
        return kind == Kind.HOTEL ? Math.max(0, hotelRate) : Math.max(0, bnbRate);
    }

    /** A lodged tourist's stay: the rolled stay + the lodging bonus, judged at ARRIVAL only (L1). */
    public static int lodgedStayDays(int rolledDays, int bonusDays, boolean lodged) {
        return Math.max(1, rolledDays) + (lodged ? Math.max(0, bonusDays) : 0);
    }

    // ------------------------------------------------------------ open predicates' arithmetic (L4/L5)

    /** A built hotel is OPEN when an ACTIVE, uninjured SHOPKEEPER citizen is on staff (the innkeeper, the barkeep precedent). */
    public static boolean staffPresent(boolean anyActiveUninjuredShopkeeper) {
        return anyActiveUninjuredShopkeeper;
    }

    /**
     * Stock gate for NEW assignments tonight: the house's food draw
     * must be coverable by the town food chest. An unreadable chest
     * (-1) is unknown, not zero — it closes the house to new guests
     * (the tavern's rule: a dry or unreadable chest means no guests
     * that night). Guests already holding rooms are unaffected —
     * this predicate is consulted only at assignment.
     */
    public static boolean stockCovers(int foodUnitsAvailable, int foodPerDay) {
        return foodUnitsAvailable >= Math.max(0, foodPerDay);
    }

    /** A hotel that can take guests tonight: enabled, staffed, and stocked for new assignments. */
    public static boolean hotelOpen(boolean enabled, boolean staffed, int foodUnitsAvailable, int foodPerDay) {
        return enabled && staffed && stockCovers(foodUnitsAvailable, foodPerDay);
    }

    /**
     * A citizen B&B is open while its householder is ACTIVE,
     * uninjured, and HOME (not touring, not away) — and stocked.
     * A player B&B is open while flagged (a player's comings and
     * goings are not simulated anywhere in this system).
     */
    public static boolean bnbOpen(boolean enabled, boolean flagged, boolean citizenHouse,
                                  boolean householderActive, boolean householderInjured, boolean householderAway,
                                  int foodUnitsAvailable, int foodPerDay) {
        if (!enabled || !flagged) return false;
        if (citizenHouse && (!householderActive || householderInjured || householderAway)) return false;
        return stockCovers(foodUnitsAvailable, foodPerDay);
    }

    /** Rooms of a designated hotel: the validator's counted beds, clamped to the band (min 4, cap 12). */
    public static int designatedHotelRooms(int countedBeds) {
        return Math.max(DESIGNATED_HOTEL_MIN_ROOMS, Math.min(DESIGNATED_HOTEL_MAX_ROOMS, countedBeds));
    }

    /** Rooms of a BUILT hotel: the config count. */
    public static int builtHotelRooms(int configRooms) {
        return Math.max(0, configRooms);
    }

    // ------------------------------------------------------------ the B&B flag (L4, Q1 settled)

    /**
     * Whether a §52 unit may be flagged as a B&B — the refusal line,
     * or null when it may. The unit must be owned by a CITIZEN or a
     * PLAYER (a TOWN-owned unit cannot be a B&B — the town's scale
     * is the hotel). A citizen B&B's householder is its owner-tenant:
     * the unit's tenant must be the owning citizen themselves; a
     * citizen-owned unit tenanted by someone else is a rental, and
     * its landlord does not keep a B&B in somebody else's home. A
     * player-owned unit carries no tenancy condition. The seat's
     * RESERVED unit is never a B&B (it is not owned by anyone).
     * The same sentences print on both interface legs.
     */
    public static String bnbFlagError(String ownerType, String ownerId, String tenant, boolean reserved) {
        if (reserved) return "That unit is the ruler's residence — it is never a B&B.";
        String type = ownerType == null ? "" : ownerType;
        return switch (type) {
            case "PLAYER" -> null;
            case "CITIZEN" -> {
                if (tenant == null || tenant.isBlank() || !tenant.equals(ownerId))
                    yield "A citizen's B&B is kept by its owner-tenant — this unit's tenant is not its owning citizen, so it is a rental, not a B&B.";
                yield null;
            }
            case "TOWN" -> "A town-owned unit cannot be a B&B — the town's scale is the hotel; a town does not run spare rooms.";
            default -> "That unit has no citizen or player owner of record — it cannot be a B&B.";
        };
    }

    /** Whether the flag may be set (the boolean form of bnbFlagError). */
    public static boolean bnbEligible(String ownerType, String ownerId, String tenant, boolean reserved) {
        return bnbFlagError(ownerType, ownerId, tenant, reserved) == null;
    }

    // ------------------------------------------------------------ runway class (§65.5)

    /**
     * The hotel is QUEUE_INSTITUTION-class (brief §0): under a short
     * runway the Director does not START one — the pause binds starts
     * only; a hotel already ACTIVE finishes. Player-ordered starts
     * (designate / approve) are never runway-gated. Wired through the
     * same BuildEngine runway gate the §68 seat installed.
     */
    public static boolean directorMayStartHotel(boolean shortRunway) {
        return !shortRunway;
    }

    // ------------------------------------------------------------ villages (§64 census, L6)

    /** A village's lodging, read by the census: beds in village houses beyond the resident count, capped at 4. */
    public static int villageSpareBeds(int beds, int residents) {
        return Math.max(0, Math.min(VILLAGE_SPARE_BED_CAP, beds - Math.max(0, residents)));
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
