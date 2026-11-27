package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
/** Player-designated building validation (Tyler 2026-11-27). */
class BuildingValidatorTest {
    @Test void prisonChecklist() {
        var ok = BuildingValidator.validate("PRISON", 200, Set.of("cells", "guard"), true);
        assertTrue(ok.pass());
        var noGuard = BuildingValidator.validate("PRISON", 200, Set.of("cells"), true);
        assertFalse(noGuard.pass());
        assertTrue(noGuard.failures().toString().contains("guard"));
        var foreign = BuildingValidator.validate("PRISON", 200, Set.of("cells", "guard"), false);
        assertFalse(foreign.pass());
        var tiny = BuildingValidator.validate("PRISON", 20, Set.of("cells", "guard"), true);
        assertFalse(tiny.pass());
    }
    @Test void schoolAndTemplePoints() {
        assertTrue(BuildingValidator.validate("SCHOOL", 100, Set.of("classroom"), true).pass());
        assertFalse(BuildingValidator.validate("SCHOOL", 100, Set.of(), true).pass());
        assertTrue(BuildingValidator.validate("TEMPLE", 100, Set.of("altar"), true).pass());
        assertTrue(BuildingValidator.validate("WAREHOUSE", 100, Set.of(), true).pass()); // no points required
    }
    @Test void capacityDerivedFromBuild() {
        assertEquals(6, BuildingValidator.capacityFrom("PRISON", Map.of("cells", 6)));
        assertEquals(12, BuildingValidator.capacityFrom("SCHOOL", Map.of("desks", 12)));
        assertEquals(4, BuildingValidator.capacityFrom("HUT", Map.of("beds", 4)));
        assertEquals(0, BuildingValidator.capacityFrom("PRISON", Map.of())); // no cells counted = holds nobody
    }
    @Test void securityNeverAboveCatalogMax() {
        assertEquals(BuildingValidator.MAX_SECURITY, BuildingValidator.prisonSecurity(1.0, true, true), 0.001);
        assertTrue(BuildingValidator.prisonSecurity(0.3, false, false) < 0.3);
        assertTrue(BuildingValidator.prisonSecurity(0.9, true, true) <= BuildingValidator.MAX_SECURITY);
    }
    @Test void designationRights() {
        assertTrue(BuildingValidator.mayDesignate(true, false, false));
        assertTrue(BuildingValidator.mayDesignate(false, true, false));
        assertTrue(BuildingValidator.mayDesignate(false, false, true));
        assertFalse(BuildingValidator.mayDesignate(false, false, false));
    }
}
