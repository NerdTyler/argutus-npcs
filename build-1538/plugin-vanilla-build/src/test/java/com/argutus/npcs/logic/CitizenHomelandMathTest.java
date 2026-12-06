package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.CitizenHomelandMath.*;

/**
 * §75 (1.5.38): citizen homeland bonuses — Tyler's "Give citizens race
 * bonuses for their citizenship / dont mess with player stuff / Make
 * it separate." These tests pin the MIRROR of the Factions homeland
 * law (HomelandSynergy.strengthFor + scaled) as the citizen track
 * applies it: tier mapping, the ethnostate honorary exclusion,
 * melting-pot all-races, half-strength math (linear for magnitudes,
 * interpolated for damage factors — a halving at half strength is a
 * quarter reduction), the land/hook fail-closed defaults (answered
 * here as zero strength for any unreadable input), and the named
 * no-op set. The glue (NpcManager) is exercised live; the law is
 * proven here against the production math.
 */
class CitizenHomelandMathTest {

    private static final double EPS = 1e-9;

    // ---------- tier mapping ----------

    @Test void ethnostateStateRaceFullStrength() {
        assertEquals(1.0, strengthFor("ETHNOSTATE", "VAMPIRE", "VAMPIRE"), EPS);
        assertEquals(1.0, strengthFor("ETHNOSTATE", "DWARF", "DWARF"), EPS);
    }

    @Test void ethnostateHonoraryCitizenGetsNothing() {
        // The second-class rule, mirrored: a non-state citizen in an
        // ethnostate gets NOTHING — not half, nothing.
        assertEquals(0.0, strengthFor("ETHNOSTATE", "VAMPIRE", "DWARF"), EPS);
        assertEquals(0.0, strengthFor("ETHNOSTATE", "DWARF", "ELF"), EPS);
        // No readable state race -> nobody is the state race.
        assertEquals(0.0, strengthFor("ETHNOSTATE", null, "DWARF"), EPS);
        assertEquals(0.0, strengthFor("ETHNOSTATE", "", "DWARF"), EPS);
    }

    @Test void dominantStateRaceHalfOnly() {
        assertEquals(0.5, strengthFor("DOMINANT", "ORC", "ORC"), EPS);
        assertEquals(0.0, strengthFor("DOMINANT", "ORC", "HUMAN"), EPS);
        assertEquals(0.0, strengthFor("DOMINANT", null, "ORC"), EPS);
    }

    @Test void meltingPotEveryRaceHalf() {
        // Any known race — including tags that are no-ops elsewhere —
        // stands at half strength in a melting pot; the per-race
        // helpers decide what that strength buys.
        for (String race : new String[]{"HUMAN", "ELF", "DWARF", "ORC", "HALFLING",
                "TIEFLING", "VAMPIRE", "DEMON", "MERFOLK", "TREANT", "AARAKOCRA"}) {
            assertEquals(0.5, strengthFor("MELTING_POT", null, race), EPS, race);
            assertEquals(0.5, strengthFor("MELTING_POT", "DWARF", race), EPS, race);
        }
    }

    @Test void foundingMixedUnknownAndNullGiveNothing() {
        // FOUNDING / MIXED / garbage / hook-down (null) all fail closed.
        assertEquals(0.0, strengthFor("FOUNDING", "DWARF", "DWARF"), EPS);
        assertEquals(0.0, strengthFor("MIXED", "DWARF", "DWARF"), EPS);
        assertEquals(0.0, strengthFor("WHATEVER", "DWARF", "DWARF"), EPS);
        assertEquals(0.0, strengthFor(null, "DWARF", "DWARF"), EPS);
        assertEquals(0.0, strengthFor("", "DWARF", "DWARF"), EPS);
    }

    @Test void nullOrBlankRaceGetsNothing() {
        assertEquals(0.0, strengthFor("ETHNOSTATE", "DWARF", null), EPS);
        assertEquals(0.0, strengthFor("MELTING_POT", null, null), EPS);
        assertEquals(0.0, strengthFor("MELTING_POT", null, ""), EPS);
        assertEquals(0.0, strengthFor("DOMINANT", "DWARF", "  "), EPS);
    }

    @Test void caseBridgeBetweenTheTwoStores() {
        // Factions stores lowercase ids, NPCs stores uppercase tags;
        // status strings may arrive in enum or display case.
        assertEquals(1.0, strengthFor("ETHNOSTATE", "dwarf", "DWARF"), EPS);
        assertEquals(1.0, strengthFor("ethnostate", "DWARF", "DWARF"), EPS);
        assertEquals(0.5, strengthFor("Dominant", "orc", "ORC"), EPS);
        assertEquals(0.5, strengthFor("Melting_Pot", null, "elf"), EPS);
    }

    // ---------- half-strength math ----------

    @Test void scaledIsLinear() {
        assertEquals(0.10, scaled(0.10, 1.0), EPS);
        assertEquals(0.05, scaled(0.10, 0.5), EPS);
        assertEquals(0.025, scaled(0.05, 0.5), EPS);
        assertEquals(0.0, scaled(0.15, 0.0), EPS);
    }

    @Test void damageFactorMirror() {
        // The brief's example, pinned: a halving bonus at half
        // strength is a QUARTER reduction (0.75), not a halving of
        // the damage and not full protection.
        assertEquals(0.5, damageFactor(0.5, 1.0), EPS);
        assertEquals(0.75, damageFactor(0.5, 0.5), EPS);
        assertEquals(1.0, damageFactor(0.5, 0.0), EPS);
        assertEquals(0.875, damageFactor(0.5, 0.25), EPS);
        assertEquals(1.0, damageFactor(1.0, 1.0), EPS);
    }

    @Test void treantRadiusPair() {
        assertEquals(8, treantRadius(0.0));
        assertEquals(12, treantRadius(0.5));
        assertEquals(12, treantRadius(1.0));
    }

    @Test void oreTestMirror() {
        assertTrue(isOre("COAL_ORE"));
        assertTrue(isOre("DEEPSLATE_DIAMOND_ORE"));
        assertTrue(isOre("GOLD_ORE"));
        assertTrue(isOre("ANCIENT_DEBRIS"));
        assertFalse(isOre("STONE"));
        assertFalse(isOre("IRON_BLOCK"));
        assertFalse(isOre("ORE"));
        assertFalse(isOre(null));
    }

    // ---------- per-race helpers ----------

    @Test void raceChanceHelpersAtFullAndHalf() {
        // Dwarf ore: 0.10 full, 0.05 half, 0 for anyone else.
        assertEquals(0.10, oreDoubleChance("DWARF", 1.0), EPS);
        assertEquals(0.05, oreDoubleChance("DWARF", 0.5), EPS);
        assertEquals(0.0, oreDoubleChance("DWARF", 0.0), EPS);
        assertEquals(0.0, oreDoubleChance("HUMAN", 1.0), EPS);
        // Halfling crop: 0.15 full, 0.075 half.
        assertEquals(0.15, cropDoubleChance("HALFLING", 1.0), EPS);
        assertEquals(0.075, cropDoubleChance("HALFLING", 0.5), EPS);
        assertEquals(0.0, cropDoubleChance("DWARF", 1.0), EPS);
        // Human XP (the named analogue): 0.05 full, 0.025 half.
        assertEquals(0.05, xpBonusChance("HUMAN", 1.0), EPS);
        assertEquals(0.025, xpBonusChance("HUMAN", 0.5), EPS);
        assertEquals(0.0, xpBonusChance("ELF", 1.0), EPS);
        // Orc melee multiplier: 1.05 full, 1.025 half, 1.0 others.
        assertEquals(1.05, meleeMultiplier("ORC", 1.0), EPS);
        assertEquals(1.025, meleeMultiplier("ORC", 0.5), EPS);
        assertEquals(1.0, meleeMultiplier("DWARF", 1.0), EPS);
        // Elf speed: 0.05 full, 0.025 half.
        assertEquals(0.05, speedBonus("ELF", 1.0), EPS);
        assertEquals(0.025, speedBonus("ELF", 0.5), EPS);
        assertEquals(0.0, speedBonus("ORC", 1.0), EPS);
        // Tiefling rebuke: 0.10 full, 0.05 half.
        assertEquals(0.10, rebukeChance("TIEFLING", 1.0), EPS);
        assertEquals(0.05, rebukeChance("TIEFLING", 0.5), EPS);
        assertEquals(0.0, rebukeChance("DEMON", 1.0), EPS);
    }

    @Test void dormantFactorsPinned() {
        // Vampire sunlight + Demon water factors exist and are
        // pinned even though v1 has no citizen damage source for
        // them (SPEC §75 dormant set).
        assertEquals(0.5, sunlightFactor("VAMPIRE", 1.0), EPS);
        assertEquals(0.75, sunlightFactor("VAMPIRE", 0.5), EPS);
        assertEquals(1.0, sunlightFactor("VAMPIRE", 0.0), EPS);
        assertEquals(1.0, sunlightFactor("HUMAN", 1.0), EPS);
        assertEquals(0.5, waterFactor("DEMON", 1.0), EPS);
        assertEquals(0.75, waterFactor("DEMON", 0.5), EPS);
        assertEquals(1.0, waterFactor("TIEFLING", 1.0), EPS);
    }

    @Test void namedNoOpSet() {
        // The live set is exactly the six races with a real citizen
        // system to land on.
        for (String race : new String[]{"HUMAN", "ELF", "DWARF", "ORC", "HALFLING", "TIEFLING"})
            assertTrue(hasLiveBonus(race), race);
        // The named no-ops: AARAKOCRA (citizens don't fly), MERFOLK
        // (no dry-out clock), TREANT (no verdant aura) — and the two
        // dormant-factor races carry no LIVE bonus in v1.
        for (String race : new String[]{"AARAKOCRA", "MERFOLK", "TREANT", "VAMPIRE", "DEMON"})
            assertFalse(hasLiveBonus(race), race);
        assertFalse(hasLiveBonus(null));
        assertFalse(hasLiveBonus("UNKNOWN"));
        // No-op races are neutral through every live helper even at
        // melting-pot strength.
        for (String race : new String[]{"AARAKOCRA", "MERFOLK", "TREANT"}) {
            assertEquals(0.0, oreDoubleChance(race, 0.5), EPS, race);
            assertEquals(0.0, cropDoubleChance(race, 0.5), EPS, race);
            assertEquals(0.0, xpBonusChance(race, 0.5), EPS, race);
            assertEquals(0.0, rebukeChance(race, 0.5), EPS, race);
            assertEquals(0.0, speedBonus(race, 0.5), EPS, race);
            assertEquals(1.0, meleeMultiplier(race, 0.5), EPS, race);
        }
    }
}
