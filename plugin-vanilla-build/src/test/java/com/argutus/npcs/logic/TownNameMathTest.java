package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** §48 (1.5.13) town naming: normalisation, validation verdicts (incl. boundaries), uniqueness comparison. */
class TownNameMathTest {

    // ---- normalise ----

    @Test void normalizeTrimsAndCollapsesWhitespace() {
        assertEquals("Ash Ford", TownNameMath.normalize("  Ash   Ford  "));
        assertEquals("Ash Ford", TownNameMath.normalize("Ash\tFord"));
        assertEquals("Ash Ford", TownNameMath.normalize("Ash\n Ford"));
        assertEquals("", TownNameMath.normalize("   "));
        assertEquals("", TownNameMath.normalize(null));
        assertEquals("Duskmere", TownNameMath.normalize("Duskmere"));
    }

    // ---- validate: OK shapes ----

    @Test void validNamesPass() {
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("Ash Ford"));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("Martyr's Rest"));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("Fort-9"));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("St. Veral"));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("  Padded   Name "));
        assertTrue(TownNameMath.isValid("Kingsmere"));
    }

    // ---- validate: length boundaries (3..32 after normalise) ----

    @Test void lengthBoundaries() {
        assertEquals(TownNameMath.Verdict.TOO_SHORT, TownNameMath.validate(""));
        assertEquals(TownNameMath.Verdict.TOO_SHORT, TownNameMath.validate("Ab"));
        assertEquals(TownNameMath.Verdict.TOO_SHORT, TownNameMath.validate("  A  "));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("Abc"), "3 chars is the floor");
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("A".repeat(32)), "32 chars is the ceiling");
        assertEquals(TownNameMath.Verdict.TOO_LONG, TownNameMath.validate("A".repeat(33)));
        // Length binds before characters: a short name with a bad char reports TOO_SHORT.
        assertEquals(TownNameMath.Verdict.TOO_SHORT, TownNameMath.validate("A!"));
    }

    // ---- validate: characters + letter presence ----

    @Test void badCharsRejected() {
        assertEquals(TownNameMath.Verdict.BAD_CHARS, TownNameMath.validate("Ash_Ford"));
        assertEquals(TownNameMath.Verdict.BAD_CHARS, TownNameMath.validate("Ash!Ford"));
        assertEquals(TownNameMath.Verdict.BAD_CHARS, TownNameMath.validate("Town [North]"));
        assertEquals(TownNameMath.Verdict.BAD_CHARS, TownNameMath.validate("Town; DROP"));
        assertEquals(TownNameMath.Verdict.BAD_CHARS, TownNameMath.validate("Café ☕ Town"));
    }

    @Test void letterlessNamesRejected() {
        assertEquals(TownNameMath.Verdict.NO_LETTER, TownNameMath.validate("123"));
        assertEquals(TownNameMath.Verdict.NO_LETTER, TownNameMath.validate("9-9-9"));
        assertEquals(TownNameMath.Verdict.NO_LETTER, TownNameMath.validate("..."));
        assertEquals(TownNameMath.Verdict.OK, TownNameMath.validate("9th Legion"), "digits fine with a letter present");
    }

    // ---- uniqueness comparison ----

    @Test void sameNameIsCaseAndWhitespaceInsensitive() {
        assertTrue(TownNameMath.sameName("Ash Ford", "ash ford"));
        assertTrue(TownNameMath.sameName("Ash  Ford", "ASH FORD"));
        assertTrue(TownNameMath.sameName("  Ash Ford ", "Ash Ford"));
        assertFalse(TownNameMath.sameName("Ash Ford", "Ashford"));
        assertFalse(TownNameMath.sameName("Ash Ford", "Ash Ford II"));
    }

    @Test void collidesAgainstExistingNames() {
        List<String> existing = List.of("Kingsmere", "Ash Ford", "Duskmere");
        assertTrue(TownNameMath.collides("ASH FORD", existing));
        assertTrue(TownNameMath.collides(" kingsmere ", existing));
        assertFalse(TownNameMath.collides("Thornvale", existing));
        assertFalse(TownNameMath.collides("Thornvale", List.of()));
        assertFalse(TownNameMath.collides("Thornvale", null));
    }
}
