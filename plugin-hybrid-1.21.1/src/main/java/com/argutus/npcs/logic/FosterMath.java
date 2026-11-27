package com.argutus.npcs.logic;

/**
 * Hostages & fostering (Tyler 2026-11-27, SPEC §28.14). A fostered
 * child is a LIVING PEACE GUARANTEE: honored guest in peace,
 * PRIVILEGED HOSTAGE in war (Tyler: "They become privliedged
 * hostages" — the detailed model is Gord's DERIVATION, flagged in
 * the spec). Nothing about their life visibly changes at the flip:
 * court, standing, education, honors intact; the host is OBLIGATED
 * to maintain their upkeep at the fostered standard (neglect is a
 * ledger dishonor against the host ruler personally). What changes
 * is FREEDOM: they cannot leave, cannot be recalled unilaterally,
 * and do not attempt escape — their honor is the lock.
 */
public final class FosterMath {
    private FosterMath() {}
    public static final String NONE = "";
    public static final String FOSTERED = "FOSTERED";
    public static final String PRIVILEGED_HOSTAGE = "PRIVILEGED_HOSTAGE";
    /** Back-compat alias for data written by the first v1.1 build. */
    public static final String HOSTAGE = PRIVILEGED_HOSTAGE;

    /** Status follows the war state between sender and host, automatically — and ONLY then. */
    public static String statusFor(boolean fostered, boolean atWar) {
        if (!fostered) return NONE;
        return atWar ? PRIVILEGED_HOSTAGE : FOSTERED;
    }
    /** At adulthood the ward returns home by default (or stays by mutual agreement — recorded, legal). In war, majority does NOT dissolve the pledge. */
    public static boolean returnsAtAdulthood(boolean adult, boolean stayAgreed, boolean atWar) { return adult && !stayAgreed && !atWar; }
    /** Protected class: a fostered child / privileged hostage can never be captured, jailed, or held as a regular POW. */
    public static boolean captureAllowed(String fosterStatus) { return NONE.equals(fosterStatus); }
    /** The host owes fostered-standard upkeep in peace AND war; neglect is a dishonor on the host ruler personally. */
    public static boolean upkeepOwed(String fosterStatus) { return FOSTERED.equals(fosterStatus) || PRIVILEGED_HOSTAGE.equals(fosterStatus); }

    /** Release paths for a privileged hostage — peace (default return at signing), exchange, rescue raid. Nothing else. */
    public static boolean releaseAllowed(String fosterStatus, String path) {
        if (!PRIVILEGED_HOSTAGE.equals(fosterStatus)) return true;
        return switch (path == null ? "" : path) {
            case "PEACE_TERMS", "EXCHANGE", "RESCUE_RAID" -> true;
            default -> false; // UNILATERAL_RECALL and ESCAPE are not paths — the honor is the lock
        };
    }

    /** Harm weights for the atrocity ledger: a privileged hostage is the heaviest entry the system has. */
    public static int harmWeight(String victimClass) {
        return switch (victimClass == null ? "" : victimClass) {
            case "PRIVILEGED_HOSTAGE" -> 100;
            case "NAMED_KIN" -> 80;
            case "CIVILIAN" -> 50;
            case "SOLDIER" -> 30;
            default -> 10;
        };
    }
    public static String harmClass() { return "HIGHEST"; }
}
