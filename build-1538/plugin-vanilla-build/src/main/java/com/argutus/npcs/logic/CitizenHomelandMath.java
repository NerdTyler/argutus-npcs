package com.argutus.npcs.logic;

/**
 * CITIZEN HOMELAND BONUSES (SPEC §75, 1.5.38 — Tyler's orders
 * 2026-12-01: "Give citizens race bonuses for their citizenship" /
 * "But dont mess with player stuff" / "Make it separate").
 *
 * A SEPARATE citizen-side track inside ArgutusNPCs only. The
 * magnitudes below mirror the Factions homeland-synergy table
 * (com.argutus.factions.logic.HomelandSynergy) value-for-value, and
 * the tier/strength law mirrors its strengthFor — but nothing here
 * reads or writes Factions or Races code: composition arrives
 * through the existing FactionsHook reads, and every effect lands
 * on citizen systems only (live work drops, guard damage, citizen
 * XP, citizen entity attributes, citizen damage reactions). Player
 * paths never consult this class.
 *
 * THE MIRROR, pinned by CitizenHomelandMathTest:
 *   strength — ETHNOSTATE: state race 1.0, anyone else 0.0 (the
 *     honorary/second-class exclusion, same as players). DOMINANT:
 *     state race 0.5, anyone else 0.0. MELTING_POT: any known race
 *     0.5. FOUNDING / MIXED / unknown / unreadable: 0.0 — the
 *     fail-closed default (hook down = no composition = no bonus).
 *   additive magnitudes scale linearly: scaled(base, s) = base × s.
 *   damage factors interpolate toward 1.0: damageFactor(f, s) =
 *     1 − (1 − f) × s — a halving at full strength is 0.5, at half
 *     strength 0.75 (a quarter reduction), at zero strength 1.0.
 *
 * CASE BRIDGE (named): Factions stores race ids lowercase ("dwarf"),
 * NPCs stores citizen race tags uppercase ("DWARF", subrace
 * "VAMPIRE"). The comparisons below are case-insensitive so the two
 * stores meet; the tier semantics are otherwise the player law
 * verbatim.
 *
 * Race tags here are EFFECTIVE tags (MigrationMath.effectiveRaceTag:
 * the subrace wins) — a vampire citizen's homeland race is VAMPIRE,
 * exactly as composition itself reads a person.
 */
public final class CitizenHomelandMath {
    private CitizenHomelandMath() {}

    // ---- full-strength magnitudes (the Factions table, mirrored) ----

    /** Human: +5% citizen XP gain. TRANSLATION (SPEC §75 named call): the player
     *  bonus is +5% JOB PAYOUTS; citizens have no job payouts, so the citizen
     *  analogue is XP — the one citizen progression currency live work pays. */
    public static final double HUMAN_XP_BONUS = 0.05;
    /** Elf: +5% movement speed (ADD_SCALAR on the entity attribute). */
    public static final double ELF_SPEED_BONUS = 0.05;
    /** Dwarf: chance an ore block's real drops double (live citizen mining). */
    public static final double DWARF_ORE_DOUBLE_CHANCE = 0.10;
    /** Vampire: sunlight damage factor. DORMANT in v1 — citizens take no
     *  sunlight damage in the current embodiment (no sun-burn system touches
     *  citizen entities in either plugin), so there is nothing to halve; the
     *  factor is pinned here for the day a citizen sun-damage source exists. */
    public static final double VAMPIRE_SUNLIGHT_FACTOR = 0.5;
    /** Orc: +5% melee damage (citizen guards). */
    public static final double ORC_MELEE_BONUS = 0.05;
    /** Halfling: chance a harvest's real drops double (live citizen farming). */
    public static final double HALFLING_CROP_DOUBLE_CHANCE = 0.15;
    /** Tiefling: Hellish Rebuke trigger chance. Citizens carry no base rebuke
     *  (their subrace shows in record math only), so the homeland points ARE
     *  the citizen trigger chance — not an addition to a base 20%. */
    public static final double TIEFLING_REBUKE_CHANCE = 0.10;
    /** Demon: water/rain damage factor. DORMANT in v1 — citizens take no
     *  water/rain damage (the demon water-acid is a player-only effects-engine
     *  mechanic). Drowning is an air mechanic and is explicitly NOT mapped. */
    public static final double DEMON_WATER_FACTOR = 0.5;
    /** Treant: Verdant Presence radius at full / base. DORMANT in v1 —
     *  citizens project no verdant aura, so there is no radius to widen. */
    public static final int TREANT_RADIUS_FULL = 12;
    public static final int TREANT_RADIUS_BASE = 8;

    // ---- the tier law (mirror of HomelandSynergy.strengthFor) ----

    /**
     * Homeland strength for one citizen. compositionStatus is the
     * FactionInfo string ("ETHNOSTATE" / "DOMINANT" / "MELTING_POT" /
     * "FOUNDING" / "MIXED"); stateRace the FactionInfo composition
     * race (may be null); citizenRaceTag the citizen's effective tag.
     * Any missing piece answers 0.0 — fail-closed.
     */
    public static double strengthFor(String compositionStatus, String stateRace, String citizenRaceTag) {
        if (compositionStatus == null || citizenRaceTag == null || citizenRaceTag.isBlank()) return 0.0;
        return switch (compositionStatus.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "ETHNOSTATE" -> sameRace(stateRace, citizenRaceTag) ? 1.0 : 0.0;
            case "DOMINANT" -> sameRace(stateRace, citizenRaceTag) ? 0.5 : 0.0;
            case "MELTING_POT" -> 0.5;
            default -> 0.0;
        };
    }

    private static boolean sameRace(String stateRace, String citizenRaceTag) {
        return stateRace != null && !stateRace.isBlank() && stateRace.equalsIgnoreCase(citizenRaceTag);
    }

    /** Scale a full-strength additive magnitude by strength (Factions' scaled, verbatim). */
    public static double scaled(double baseValue, double strength) {
        return baseValue * strength;
    }

    /**
     * A damage factor at a given strength: the factor's PROTECTION
     * scales linearly, so the factor interpolates toward 1.0 (no
     * protection). damageFactor(0.5, 1.0) = 0.5 (halved);
     * damageFactor(0.5, 0.5) = 0.75 (a quarter reduction);
     * damageFactor(0.5, 0.0) = 1.0 (untouched).
     */
    public static double damageFactor(double baseFactor, double strength) {
        return 1.0 - (1.0 - baseFactor) * strength;
    }

    /** Treant radius pair (Factions FULL/BASE): any strength at all widens to FULL. */
    public static int treantRadius(double strength) {
        return strength > 0 ? TREANT_RADIUS_FULL : TREANT_RADIUS_BASE;
    }

    /** The Factions ore test, verbatim: name ends "_ORE", or ANCIENT_DEBRIS. */
    public static boolean isOre(String materialName) {
        return materialName != null && (materialName.endsWith("_ORE") || materialName.equals("ANCIENT_DEBRIS"));
    }

    // ---- per-race live helpers (0 / neutral for every other race) ----

    /** Dwarf ore double-drop chance at this strength; 0 for non-dwarves. */
    public static double oreDoubleChance(String citizenRaceTag, double strength) {
        return "DWARF".equals(citizenRaceTag) ? scaled(DWARF_ORE_DOUBLE_CHANCE, strength) : 0.0;
    }

    /** Halfling crop double-drop chance at this strength; 0 for non-halflings. */
    public static double cropDoubleChance(String citizenRaceTag, double strength) {
        return "HALFLING".equals(citizenRaceTag) ? scaled(HALFLING_CROP_DOUBLE_CHANCE, strength) : 0.0;
    }

    /** Human bonus-XP chance at this strength; 0 for non-humans. */
    public static double xpBonusChance(String citizenRaceTag, double strength) {
        return "HUMAN".equals(citizenRaceTag) ? scaled(HUMAN_XP_BONUS, strength) : 0.0;
    }

    /** Orc melee damage multiplier at this strength; 1.0 for non-orcs. */
    public static double meleeMultiplier(String citizenRaceTag, double strength) {
        return "ORC".equals(citizenRaceTag) ? 1.0 + scaled(ORC_MELEE_BONUS, strength) : 1.0;
    }

    /** Elf movement-speed ADD_SCALAR amount at this strength; 0 for non-elves. */
    public static double speedBonus(String citizenRaceTag, double strength) {
        return "ELF".equals(citizenRaceTag) ? scaled(ELF_SPEED_BONUS, strength) : 0.0;
    }

    /** Tiefling rebuke trigger chance at this strength; 0 for non-tieflings. */
    public static double rebukeChance(String citizenRaceTag, double strength) {
        return "TIEFLING".equals(citizenRaceTag) ? scaled(TIEFLING_REBUKE_CHANCE, strength) : 0.0;
    }

    /** Vampire sunlight factor at this strength (DORMANT in v1 — see the constant). */
    public static double sunlightFactor(String citizenRaceTag, double strength) {
        return "VAMPIRE".equals(citizenRaceTag) ? damageFactor(VAMPIRE_SUNLIGHT_FACTOR, strength) : 1.0;
    }

    /** Demon water/rain factor at this strength (DORMANT in v1 — see the constant). */
    public static double waterFactor(String citizenRaceTag, double strength) {
        return "DEMON".equals(citizenRaceTag) ? damageFactor(DEMON_WATER_FACTOR, strength) : 1.0;
    }

    /**
     * The LIVE set: races whose homeland bonus acts on a real citizen
     * system in v1. VAMPIRE and DEMON carry dormant factors only;
     * MERFOLK (no citizen dry-out clock), TREANT (no citizen verdant
     * aura) and AARAKOCRA (citizens do not fly) carry no live bonus —
     * the named no-ops of SPEC §75.
     */
    public static boolean hasLiveBonus(String citizenRaceTag) {
        if (citizenRaceTag == null) return false;
        return switch (citizenRaceTag) {
            case "HUMAN", "ELF", "DWARF", "ORC", "HALFLING", "TIEFLING" -> true;
            default -> false;
        };
    }
}
