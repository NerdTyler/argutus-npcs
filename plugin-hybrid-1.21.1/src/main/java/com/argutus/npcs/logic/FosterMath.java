package com.argutus.npcs.logic;

/**
 * Hostages & fostering (Tyler 2026-11-27, SPEC §28.14). A fostered
 * child is a LIVING PEACE GUARANTEE: guest in peace, HOSTAGE
 * (protected class) if war comes between sender and host.
 * Harming a fostered child/hostage is an atrocity of the highest
 * class + house grievance. Peacetime hostage-taking outside
 * fosterage does not exist — kidnapping is not a system.
 */
public final class FosterMath {
    private FosterMath() {}
    public static final String NONE = "";
    public static final String FOSTERED = "FOSTERED";
    public static final String HOSTAGE = "HOSTAGE";
    /** Status follows the war state between sender and host, automatically. */
    public static String statusFor(boolean fostered, boolean atWar) {
        if (!fostered) return NONE;
        return atWar ? HOSTAGE : FOSTERED;
    }
    /** At adulthood the ward returns home by default (or stays by mutual agreement — recorded, legal). */
    public static boolean returnsAtAdulthood(boolean adult, boolean stayAgreed) { return adult && !stayAgreed; }
    /** Protected class: a fostered child/hostage can never be captured, jailed, or held as a regular POW. */
    public static boolean captureAllowed(String fosterStatus) { return NONE.equals(fosterStatus); }
    /** The harm class for the atrocity ledger: the highest. */
    public static String harmClass() { return "HIGHEST"; }
}
