package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
/** §92.2 tariff pure math (1.5.55). */
class TariffMathTest {
    @Test void primitiveFormsAndDefaults() {
        assertEquals("tribute", TariffMath.tariffName("warband"));
        assertEquals("tolls", TariffMath.tariffName("feudal"));
        assertEquals(0, TariffMath.defaultRate("anarchist"), 0.001);
        assertTrue(TariffMath.defaultRate("warband") > TariffMath.defaultRate("oligarchy"));
    }
    @Test void lawBands() {
        assertEquals(0.25, TariffMath.clampRate("republic", 0.9), 0.001);
        assertEquals(0, TariffMath.clampRate("anarchist", 0.5), 0.001);
        assertTrue(TariffMath.requiresBallot("republic"));
        assertFalse(TariffMath.requiresBallot("oligarchy"));
        assertTrue(TariffMath.exemptionsSold("oligarchy"));
        assertFalse(TariffMath.exemptionsSold("republic"));
    }
    @Test void effectiveRate() {
        assertEquals(1.0, TariffMath.effectiveRate(0.1, 0.02, false, false, true), 0.001);
        assertEquals(0, TariffMath.effectiveRate(0.1, 0.02, false, true, false), 0.001);
        assertEquals(0.02, TariffMath.effectiveRate(0.1, 0.02, true, false, false), 0.001);
        assertEquals(0.1, TariffMath.effectiveRate(0.1, 0.02, false, false, false), 0.001);
        assertEquals(100, TariffMath.tariffDue(1000, 0.1), 0.001);
    }
    @Test void smuggling() {
        assertTrue(TariffMath.smuggleAttemptChance(1.0, true) > TariffMath.smuggleAttemptChance(0.05, false));
        assertTrue(TariffMath.smuggleCatchChance(0.05, false) > TariffMath.smuggleCatchChance(0.9, false));
        assertTrue(TariffMath.smuggleCatchChance(0.05, true) < 0.05);
        assertEquals(300, TariffMath.smuggleFine(100, 3, 5000), 0.001);
    }
    @Test void pricePainPolitics() {
        assertTrue(TariffMath.pricePain("republic", 0.2, 3) > TariffMath.pricePain("fascist", 0.2, 3));
        assertEquals(0, TariffMath.pricePain("republic", 0.2, 0), 0.001);
        assertTrue(TariffMath.exitPressure(0.3, 0.25));
        assertFalse(TariffMath.exitPressure(0.1, 0.25));
    }
}
