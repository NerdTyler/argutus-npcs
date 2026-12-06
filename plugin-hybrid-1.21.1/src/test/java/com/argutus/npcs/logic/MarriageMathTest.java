package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
/** Player-citizen marriage math + lineage record shape (Tyler 2026-11-27, SPEC §28.11). */
class MarriageMathTest {
    @Test void eligibilityDefaults() {
        assertTrue(MarriageMath.eligible(true, true, true, true));
        assertFalse(MarriageMath.eligible(false, true, true, true));  // child
        assertFalse(MarriageMath.eligible(true, false, true, true));  // already married
        assertFalse(MarriageMath.eligible(true, true, false, true));  // dead
        assertFalse(MarriageMath.eligible(true, true, true, false));  // worker hire, not citizen
    }
    @Test void acceptanceMovesWithConditions() {
        double content = MarriageMath.acceptChance(0.55, 0, 90, 0, true);
        double miserable = MarriageMath.acceptChance(0.55, 6, 20, 5, true);
        assertTrue(content > miserable);
        assertTrue(content <= 0.95 && miserable >= 0.05);
        assertTrue(MarriageMath.acceptChance(0.55, 0, 50, 0, false) < MarriageMath.acceptChance(0.55, 0, 50, 0, true));
        assertTrue(MarriageMath.accepted(0.55, 0.54));
        assertFalse(MarriageMath.accepted(0.55, 0.56));
    }
    @Test void childRaceBlend() {
        assertEquals("VAMPIRE", MarriageMath.childRace("VAMPIRE", "VAMPIRE", 0.9));
        assertEquals("ELF", MarriageMath.childRace("", "ELF", 0.1));        // unknown player race -> citizen parent
        assertEquals("DWARF", MarriageMath.childRace("DWARF", "HUMAN", 0.2));
        assertEquals("HUMAN", MarriageMath.childRace("DWARF", "HUMAN", 0.8));
    }
    @Test void lineageRecordShape() {
        assertEquals("player:abc-123", MarriageMath.lineageRecord("abc-123"));
        assertEquals("", MarriageMath.lineageRecord(""));
        assertEquals("", MarriageMath.lineageRecord(null));
    }
}
