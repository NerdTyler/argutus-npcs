package com.argutus.npcs.logic;

import java.util.*;

/**
 * Player-designated buildings (Tyler 2026-11-27): NO player is ever
 * REQUIRED to build — the catalog + citizen builders cover every
 * type. But a player who builds well may DESIGNATE their own
 * structure as a building type. Validation is FUNCTIONAL ONLY:
 * required designated points inside the region, footprint/volume
 * bands, and capacity DERIVED from the build (cells = prison
 * capacity, beds = housing, desks = school capacity). Quality
 * (e.g. prison security from wall materials) may reach the TOP of
 * the catalog band by craft — never above it (balance law).
 */
public final class BuildingValidator {

    private BuildingValidator() {}

    /** Catalog maximum prison security — player craft can match, never exceed. */
    public static final double MAX_SECURITY = 0.85;

    /** Required functional points per type (designated via /npc point <name>). */
    public static Set<String> requiredPoints(String type) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "PRISON", "JAIL" -> Set.of("cells", "guard");
            case "SCHOOL" -> Set.of("classroom");
            case "TEMPLE", "SHRINE", "CATHEDRAL" -> Set.of("altar");
            case "PORT" -> Set.of("dock");
            case "EMBASSY" -> Set.of("desk", "banner", "archive");
            // §68 (1.5.34, S9): the ruler's seat needs its office — a desk point
            // (the counter/desk-row interior in the validator's vocabulary);
            // its bed is judged by designationUnitsOk below.
            case "RULERS_SEAT" -> Set.of("desk");
            default -> Set.of();
        };
    }

    /** Footprint band {minArea, maxArea} in blocks^2 per type (0 max = unbounded). */
    public static int[] areaBand(String type) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "SHRINE" -> new int[]{9, 100};
            case "JAIL" -> new int[]{16, 225};
            case "SCHOOL" -> new int[]{36, 900};
            case "PRISON" -> new int[]{49, 1600};
            case "TEMPLE" -> new int[]{36, 900};
            case "CATHEDRAL" -> new int[]{100, 2500};
            case "PORT" -> new int[]{36, 1600};
            default -> new int[]{9, 2500};
        };
    }

    public record CheckResult(boolean pass, List<String> failures) {}

    /** The designation checklist: button stays disabled until this passes. */
    public static CheckResult validate(String type, int area, Set<String> pointsPresent, boolean inOwnClaim) {
        List<String> failures = new ArrayList<>();
        if (!inOwnClaim) failures.add("Not inside your faction's claim / tenancy");
        int[] band = areaBand(type);
        if (area < band[0]) failures.add("Footprint too small: " + area + " / " + band[0] + " required");
        if (band[1] > 0 && area > band[1]) failures.add("Footprint too large: " + area + " / max " + band[1]);
        for (String req : requiredPoints(type))
            if (!pointsPresent.contains(req)) failures.add("Missing point: " + req);
        return new CheckResult(failures.isEmpty(), failures);
    }

    /** Capacity derived from the build itself: cells, beds, or desks counted in the region. */
    public static int capacityFrom(String type, Map<String, Integer> counts) {
        return switch (type == null ? "" : type.toUpperCase()) {
            case "PRISON", "JAIL" -> counts.getOrDefault("cells", 0);
            case "SCHOOL" -> counts.getOrDefault("desks", 0);
            case "CITIZEN_HOUSE", "HUT" -> counts.getOrDefault("beds", 0);
            // §68 (1.5.34, S9): a designated apartment's capacity IS its bed
            // count, like a designated hospital's; the seat's is its bed too.
            case "APARTMENT_BLOCK", "RULERS_SEAT" -> counts.getOrDefault("beds", 0);
            // §66 (1.5.24): a designated hospital's capacity IS its bed count;
            // a designated tavern's capacity is its seating (the seats count).
            case "HOSPITAL" -> counts.getOrDefault("beds", 0);
            // §69 (1.5.34, L2): a designated hotel's capacity is its counted
            // beds, like a designated hospital's; LodgingMath clamps the
            // counted beds into the rooms band (min 4, cap 12) at read time.
            case "HOTEL" -> counts.getOrDefault("beds", 0);
            case "TAVERN" -> counts.getOrDefault("seats", 0);
            case "TEMPLE", "SHRINE", "CATHEDRAL" -> Math.max(1, counts.getOrDefault("seats", 0));
            default -> 0;
        };
    }

    /**
     * Prison security from construction: wall material strength
     * (0..1 average), cell separation, guard post presence —
     * hard-capped at the catalog maximum.
     */
    public static double prisonSecurity(double avgWallStrength, boolean cellsSeparated, boolean guardPost) {
        double s = avgWallStrength * 0.6 + (cellsSeparated ? 0.2 : 0) + (guardPost ? 0.15 : 0);
        return Math.min(MAX_SECURITY, Math.max(0.05, s));
    }

    /**
     * §68 (1.5.34, S9): the unit-count truth of a designation — an
     * APARTMENT_BLOCK designation must actually hold the 6 units its
     * template promises (beds read from the structure, the house rule),
     * and a RULERS_SEAT must hold at least one bed (the residence) —
     * its desk is a required point above. Other types carry no
     * unit-count condition. Returns a refusal line, or null when the
     * structure holds what the template promises.
     */
    public static String designationUnitsError(String type, Map<String, Integer> counts) {
        int beds = counts == null ? 0 : counts.getOrDefault("beds", 0);
        return switch (type == null ? "" : type.toUpperCase()) {
            case "APARTMENT_BLOCK" -> beds >= PropertyMath.unitsForTemplate("APARTMENT_BLOCK") ? null
                    : "An apartment block must hold its 6 units — found " + beds + " bed(s) in the footprint";
            case "RULERS_SEAT" -> beds >= 1 ? null
                    : "The ruler's seat needs a bed in its residence wing — found none in the footprint";
            case "HOTEL" -> beds >= LodgingMath.DESIGNATED_HOTEL_MIN_ROOMS ? null
                    : "A hotel must hold at least " + LodgingMath.DESIGNATED_HOTEL_MIN_ROOMS
                            + " guest beds — found " + beds + " bed(s) in the footprint";
            default -> null;
        };
    }

    /** Designation rights: leader/officer of the owning faction, or company officer on its tenancy. */
    public static boolean mayDesignate(boolean isLeader, boolean isOfficer, boolean leaderApproved) {
        return isLeader || isOfficer || leaderApproved;
    }
}
