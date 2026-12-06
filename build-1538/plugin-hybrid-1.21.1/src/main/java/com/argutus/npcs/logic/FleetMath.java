package com.argutus.npcs.logic;

/**
 * Fleet service pure logic (SPEC §29.11, R70) — no Bukkit types.
 * Naval capability is EARNED from sea-service days; fleet contracts
 * price crew + hull separately; unpaid runs the §29.2 WARNING -> VOID
 * (sail home) ladder; §29.3 caps bind on water exactly as on land.
 */
public final class FleetMath {
    private FleetMath() {}

    public enum Capability { LAND, NAVAL, DUAL_SERVICE }
    public enum FleetContract { BLOCKADE_SERVICE, CONVOY_ESCORT_SEA, PORT_GUARD_AFLOAT }

    public static FleetContract parseContract(String s) {
        if (s == null) return null;
        String n = s.trim().toUpperCase().replace('-', '_').replace(' ', '_');
        return switch (n) {
            case "BLOCKADE_SERVICE", "BLOCKADE" -> FleetContract.BLOCKADE_SERVICE;
            case "CONVOY", "CONVOY_ESCORT", "CONVOY_ESCORT_SEA", "ESCORT_SEA" -> FleetContract.CONVOY_ESCORT_SEA;
            case "PORT_GUARD_AFLOAT", "PORT_GUARD", "PORTGUARD" -> FleetContract.PORT_GUARD_AFLOAT;
            default -> null;
        };
    }

    /** Capability from the record: sea days at/over threshold earn NAVAL; a band with a land record too is DUAL-SERVICE. */
    public static Capability capabilityFor(double seaServiceDays, boolean hasLandRecord, double thresholdDays) {
        if (seaServiceDays < Math.max(1, thresholdDays)) return Capability.LAND;
        return hasLandRecord ? Capability.DUAL_SERVICE : Capability.NAVAL;
    }

    public static boolean canSignFleet(Capability cap) { return cap == Capability.NAVAL || cap == Capability.DUAL_SERVICE; }
    public static boolean canSignLand(Capability cap) { return cap == Capability.LAND || cap == Capability.DUAL_SERVICE; }

    /** One contract at a time binds the whole roster (§29.11, contract-loyal at sea unchanged). */
    public static boolean contractSlotFree(boolean bandOnAnyContract) { return !bandOnAnyContract; }

    /** BLOCKADE SERVICE additionally requires a declared war the hirer could lawfully commit its own fleet to (§B2 gates). */
    public static boolean blockadeLegal(boolean declaredWar, boolean hirerMayCommitOwnFleet) {
        return declaredWar && hirerMayCommitOwnFleet;
    }

    /** §29.3 war-host majority on water: rented strength must stay strictly under half the pooled commitment. */
    public static boolean warHostLegalOnWater(double rentedStrength, double ownStrength) {
        double total = rentedStrength + ownStrength;
        return total > 0 && rentedStrength < total * 0.5;
    }

    /** Quote split (§29.11): crew wages + hull wages where the band provides hulls; crew-only onto hirer hulls prices crew alone. */
    public static double[] quoteSplit(double perSoldierDay, int soldiers, int termDays, int bandHulls, double hullDayRate) {
        double crew = Math.max(0, perSoldierDay) * Math.max(0, soldiers) * Math.max(0, termDays);
        double hull = bandHulls > 0 ? Math.max(0, hullDayRate) * bandHulls * Math.max(0, termDays) : 0;
        return new double[]{crew, hull, crew + hull};
    }

    /** UNPAID = THEY SAIL HOME: first miss WARNING (hold station), second consecutive miss VOID + depart. Mirrors MercenaryMath.payrollStep states. */
    public static String payrollStateAfterMiss(int consecutiveMisses) {
        if (consecutiveMisses <= 0) return "ACTIVE";
        return consecutiveMisses == 1 ? "WARNING" : "VOID";
    }
    public static boolean sailsHome(String state) { return "VOID".equals(state); }
}
