package com.argutus.npcs.logic;

import java.util.List;
import java.util.Map;

/**
 * §68 (NPCs 1.5.34) — the apartment block + ruler's seat policy math:
 * the planner's density rule, the in-place upgrade's bed arithmetic
 * and guards, the one-seat-per-town verdict over project records, the
 * seat's Director start gate (runway class), and the resident line
 * the readouts print. Pure logic — project records arrive as the
 * store's own map shapes, so every rule pins in tests without a
 * server. Design: APARTMENT-MANSION-DESIGN.md (§68 brief).
 */
public final class SeatMath {
    private SeatMath() {}

    /** A4: a remaining housing deficit at/above this is covered by one apartment block instead of two more houses. */
    public static final int APARTMENT_DEFICIT = 4;
    /** A4: the beds a completed house plot gives up while its apartment upgrade builds. */
    public static final int UPGRADE_DIP_BEDS = 2;

    /** The dip warning both upgrade legs print/click identically before confirming (§68 §3 parity). */
    public static final String UPGRADE_WARNING =
            "Upgrading turns this house plot into a building site: its 2 beds come OFF the town's capacity "
            + "for the build (~3¼ h) and its tenants rehome into free town units; at completion the plot yields 6 beds.";

    // ------------------------------------------------------------ planner density rule (A4a)

    /** Whether one apartment block covers this housing deficit (tier gate lives in the planner). */
    public static boolean apartmentForDeficit(int deficit) {
        return deficit >= APARTMENT_DEFICIT;
    }

    /** The unhoused deficit the planner's threaded counts describe (citizens − housed citizens, floored at 0). */
    public static int housingDeficit(int citizens, int housedCitizens) {
        return Math.max(0, citizens - Math.max(0, housedCitizens));
    }

    // ------------------------------------------------------------ in-place upgrade (A4b)

    /** Bed capacity while the upgrade builds: the house's beds are off the books. */
    public static int bedsDuringUpgrade(int bedCapacity) {
        return Math.max(0, bedCapacity - UPGRADE_DIP_BEDS);
    }

    /** Bed capacity at completion: −2 (house) +6 (apartment) = net +4 over the pre-upgrade capacity. */
    public static int bedsAfterUpgrade(int bedCapacity) {
        return Math.max(0, bedCapacity - UPGRADE_DIP_BEDS) + PropertyMath.unitsForTemplate("APARTMENT_BLOCK");
    }

    /**
     * The Director's auto-upgrade guard (A4): it upgrades ONLY when
     * spare capacity covers the dip — bed capacity after −2 still
     * houses every citizen. Players may force an upgrade past this
     * guard, warned (UPGRADE_WARNING); the guard is a scheduling
     * choice for the Director, not an access gate.
     */
    public static boolean directorUpgradeAllowed(int bedCapacity, int citizens) {
        return bedsDuringUpgrade(bedCapacity) >= Math.max(0, citizens);
    }

    // ------------------------------------------------------------ one seat per town (S1)

    /**
     * Whether a town already holds a ruler's seat — a COMPLETE or
     * ACTIVE RULERS_SEAT project in ITS scope (SPEC §68 S1: ONE
     * seat PER TOWN). A seat project counts against a given town
     * only when:
     * (a) its {@code town-id} stamp equals that town's id, or
     * (b) it is UNSTAMPED — a designated seat (player designations
     *     carry no town stamp) or a pre-§36 capital record — whose
     *     {@code faction-id} equals the town's owning faction AND
     *     the town is that faction's capital: designated seats live
     *     at the designating faction's capital, nowhere else.
     * (Audit fix, 1.5.34 wave: the shipped verdict counted ANY
     * unstamped seat against EVERY capital-scope query and never
     * read faction-id — one faction's designated seat blocked all
     * other factions' designations and every other capital's
     * Director seat start. One-per-town had become one-per-world.)
     *
     * @param townId        the town being judged (its capital town id == its faction id)
     * @param townFactionId the faction that owns the town
     * @param townIsCapital whether the town is its faction's capital
     */
    public static boolean seatStanding(List<Map<String, Object>> projects, String townId,
                                       String townFactionId, boolean townIsCapital) {
        if (projects == null) return false;
        for (Map<String, Object> p : projects) {
            if (!"RULERS_SEAT".equals(String.valueOf(p.getOrDefault("template", "")))) continue;
            String state = String.valueOf(p.getOrDefault("state", ""));
            if (!"COMPLETE".equals(state) && !"ACTIVE".equals(state)) continue;
            Object stamped = p.get("town-id");
            boolean unstamped = stamped == null || String.valueOf(stamped).isBlank();
            if (!unstamped) {
                if (townId != null && townId.equals(String.valueOf(stamped))) return true;
                continue;
            }
            if (townIsCapital && townFactionId != null && !townFactionId.isBlank()
                    && townFactionId.equals(String.valueOf(p.getOrDefault("faction-id", "")))) return true;
        }
        return false;
    }

    /**
     * The Director start gate for the seat (S1 + §68.4 runway class):
     * no second seat, and — the seat being QUEUE_INSTITUTION-class —
     * no Director start under a short runway. A seat already ACTIVE
     * when the runway shortens finishes; the pause binds starts only.
     * Player-ordered starts (designate / approve) are not runway-gated.
     */
    public static boolean directorMayStartSeat(boolean seatStanding, boolean shortRunway) {
        return !seatStanding && !shortRunway;
    }

    // ------------------------------------------------------------ resident readout (S4, §3)

    /**
     * The resident line printed beside the mayor line on /town info
     * and the TownHub town detail (one data source, both legs):
     * who the seat's reserved unit serves under the town's CURRENT
     * mayor rail + government.
     */
    public static String residentLine(String mayorKind, String mayorName, String governmentId) {
        if (!SeatNames.hasReservedUnit(governmentId))
            return "a civic commons — no reserved residence (there is no ruler)";
        String kind = mayorKind == null ? "" : mayorKind;
        String name = mayorName == null || mayorName.isBlank() ? "the ruler" : mayorName;
        return switch (kind) {
            case "NPC" -> "residence of " + name + ", the town's ruler";
            case "PLAYER" -> "the ruler's residence — " + name + " rules from here when in town";
            case "LEADER" -> "the faction ruler's residence when visiting or ruling from this town";
            default -> "reserved for the town's ruler, whoever next holds the seat";
        };
    }
}
