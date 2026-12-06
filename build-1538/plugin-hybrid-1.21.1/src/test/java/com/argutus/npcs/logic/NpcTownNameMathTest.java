package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** §48 (1.5.13) NPC town names: pool coverage for all eleven governments + fallback, determinism, collision walk, suffix last resort. */
class NpcTownNameMathTest {

    private static final List<String> GOVERNMENTS = List.of(
            "monarchy", "republic", "warband", "theocracy", "oligarchy", "collective",
            "fascist", "junta", "anarchist", "feudal", "technocracy");

    // ---- pool coverage ----

    @Test void everyGovernmentHasARealPool() {
        for (String gov : GOVERNMENTS) {
            List<String> pool = NpcTownNameMath.poolFor(gov);
            assertTrue(pool.size() >= 8, gov + " pool must hold at least 8 names, has " + pool.size());
            assertNotSame(NpcTownNameMath.genericPool(), pool, gov + " must not fall back to generic");
            assertEquals(pool.size(), pool.stream().distinct().count(), gov + " pool has duplicates");
            for (String name : pool)
                assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate(name),
                        gov + " pool name '" + name + "' must itself pass the §48 name law");
        }
    }

    @Test void unknownAndNullGovernmentsGetTheGenericPool() {
        assertSame(NpcTownNameMath.genericPool(), NpcTownNameMath.poolFor("some-future-government"));
        assertSame(NpcTownNameMath.genericPool(), NpcTownNameMath.poolFor(null));
        assertSame(NpcTownNameMath.genericPool(), NpcTownNameMath.poolFor(""));
        assertTrue(NpcTownNameMath.genericPool().size() >= 8);
        for (String name : NpcTownNameMath.genericPool())
            assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate(name));
    }

    @Test void governmentLookupIsCaseInsensitive() {
        assertSame(NpcTownNameMath.poolFor("fascist"), NpcTownNameMath.poolFor("FASCIST"));
        assertSame(NpcTownNameMath.poolFor("monarchy"), NpcTownNameMath.poolFor("Monarchy"));
    }

    // ---- determinism ----

    @Test void pickIsDeterministic() {
        String a = NpcTownNameMath.pick("fascist", "faction-1", "Argutus", 1, 42, List.of());
        String b = NpcTownNameMath.pick("fascist", "faction-1", "Argutus", 1, 42, List.of());
        assertEquals(a, b);
        assertTrue(NpcTownNameMath.poolFor("fascist").contains(a), "an uncontested pick comes from the government pool");
    }

    @Test void pickComesFromTheRightPoolPerGovernment() {
        for (String gov : GOVERNMENTS) {
            String pick = NpcTownNameMath.pick(gov, "fac-" + gov, "Some Faction", 1, 7, List.of());
            assertTrue(NpcTownNameMath.poolFor(gov).contains(pick), gov + " picked '" + pick + "' outside its pool");
        }
        String generic = NpcTownNameMath.pick("unknown-gov", "fac-x", "Some Faction", 1, 7, List.of());
        assertTrue(NpcTownNameMath.genericPool().contains(generic));
    }

    // ---- collision walk ----

    @Test void collisionWalksToTheNextFreePoolName() {
        String first = NpcTownNameMath.pick("monarchy", "fac-9", "Royals", 1, 3, List.of());
        String second = NpcTownNameMath.pick("monarchy", "fac-9", "Royals", 1, 3, List.of(first));
        assertNotEquals(first, second);
        assertTrue(NpcTownNameMath.poolFor("monarchy").contains(second),
                "with pool names still free the walk stays in the pool");
        // Case-insensitive: a differently-cased existing name still collides.
        String third = NpcTownNameMath.pick("monarchy", "fac-9", "Royals", 1, 3, List.of(first.toUpperCase()));
        assertNotEquals(first, third);
    }

    @Test void exhaustedPoolFallsToGenericThenPrefixed() {
        // Whole monarchy pool taken -> a generic-pool name is used.
        String pick = NpcTownNameMath.pick("monarchy", "fac-9", "Royals", 1, 3, NpcTownNameMath.poolFor("monarchy"));
        assertTrue(NpcTownNameMath.genericPool().contains(pick), "expected generic fallback, got '" + pick + "'");
        // Both pools taken -> faction-prefixed pool name.
        List<String> all = new ArrayList<>(NpcTownNameMath.poolFor("monarchy"));
        all.addAll(NpcTownNameMath.genericPool());
        String prefixed = NpcTownNameMath.pick("monarchy", "fac-9", "Royals", 1, 3, all);
        assertTrue(prefixed.startsWith("Royals "), "expected faction-prefixed name, got '" + prefixed + "'");
        assertFalse(prefixed.matches("Royals \\d+"), "never the pre-§48 numbered placeholder");
    }

    @Test void suffixIsTheLastResort() {
        // Government pool + generic pool + every prefixed form taken -> Roman suffix on a pool name.
        List<String> all = new ArrayList<>(NpcTownNameMath.poolFor("junta"));
        all.addAll(NpcTownNameMath.genericPool());
        for (String n : NpcTownNameMath.poolFor("junta")) all.add("Martials " + n);
        String pick = NpcTownNameMath.pick("junta", "fac-5", "Martials", 2, 11, all);
        assertTrue(pick.endsWith(" II") || pick.endsWith(" III"), "expected a Roman-suffixed name, got '" + pick + "'");
        assertFalse(pick.matches(".* \\d+$"), "suffix is Roman, never an arabic position number");
        // And if II is taken too, the walk continues to III.
        List<String> allPlus = new ArrayList<>(all);
        allPlus.add(pick);
        String next = NpcTownNameMath.pick("junta", "fac-5", "Martials", 2, 11, allPlus);
        assertNotEquals(pick, next);
        assertTrue(next.endsWith(" III") || next.endsWith(" IV"), "got '" + next + "'");
    }

    @Test void romanNumerals() {
        assertEquals("II", NpcTownNameMath.roman(2));
        assertEquals("III", NpcTownNameMath.roman(3));
        assertEquals("IV", NpcTownNameMath.roman(4));
        assertEquals("IX", NpcTownNameMath.roman(9));
        assertEquals("XIV", NpcTownNameMath.roman(14));
        assertEquals("XXXIX", NpcTownNameMath.roman(39));
    }
}
