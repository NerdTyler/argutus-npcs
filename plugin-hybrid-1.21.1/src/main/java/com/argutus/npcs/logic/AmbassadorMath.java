package com.argutus.npcs.logic;

/**
 * Ambassadors & embassies (Tyler 2026-11-27, SPEC §28.12).
 * THE PAIRING RULE: an ambassador's channel runs at FULL strength
 * only when resident at an embassy accredited with the host
 * faction. Without an embassy the ambassador is an ENVOY-AT-LARGE
 * (half strength, no early warning). An embassy with no ambassador
 * posted is an empty office: zero effects. Building + person = the
 * instrument; neither alone suffices.
 * IMMUNITY: an accredited ambassador cannot be jailed, sentenced,
 * or held as a POW by the host — the host's remedy is EXPULSION.
 */
public final class AmbassadorMath {

    private AmbassadorMath() {}

    public static final double FULL = 1.0;
    public static final double ENVOY_AT_LARGE = 0.5;
    public static final double NONE = 0.0;

    /** Channel strength from the pairing state. */
    public static double channelStrength(boolean ambassadorPosted, boolean embassyExists, boolean residentAtEmbassy) {
        if (!ambassadorPosted) return NONE;                    // empty office / no person
        if (embassyExists && residentAtEmbassy) return FULL;   // the instrument, whole
        return ENVOY_AT_LARGE;                                 // a visitor, not an institution
    }

    /** Early warning (coalition/war sentiment) requires the full pairing. */
    public static boolean earlyWarning(boolean ambassadorPosted, boolean embassyExists, boolean residentAtEmbassy) {
        return channelStrength(ambassadorPosted, embassyExists, residentAtEmbassy) >= FULL;
    }

    /** Diplomatic immunity invariants — every jail/sentence/POW path must refuse an accredited ambassador. */
    public static boolean canBeJailed(boolean accreditedAmbassador) { return !accreditedAmbassador; }
    public static boolean canBeCaptured(boolean accreditedAmbassador) { return !accreditedAmbassador; }
    public static boolean canBeSentenced(boolean accreditedAmbassador) { return !accreditedAmbassador; }

    /** Marriage accreditation: a cross-faction marriage creates an envoy-at-large immediately (the marriage IS the first embassy). */
    public static double marriageChannel(boolean crossFaction, boolean embassyExists, boolean spouseResident) {
        if (!crossFaction) return NONE; // same-faction spouse joins the service; no pair channel exists
        return channelStrength(true, embassyExists, spouseResident);
    }

    /** One ambassador per faction-pair per side (config ambassadors.per-pair-cap). */
    public static boolean postingAllowed(int existingForPair, int cap) {
        return existingForPair < Math.max(0, cap);
    }

    /** Home ministry gate: Town tier+ with a ministry building maintains more than `freePostings` foreign postings. */
    public static boolean postingsWithinLimit(int activePostings, boolean hasMinistry, int freePostings, int ministryCap) {
        if (activePostings <= freePostings) return true;
        return hasMinistry && activePostings <= ministryCap;
    }

    /** Evacuation on war declaration: embassies evacuate automatically; the building mothballs (never lootable). */
    public static boolean evacuatesOnWar(boolean atWar) { return atWar; }
    public static boolean embassyLootable() { return false; }
}
