package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FleetMathTest {

    @Test void capabilityIsEarnedNotPicked() {
        assertEquals(FleetMath.Capability.LAND, FleetMath.capabilityFor(0, true, 10));
        assertEquals(FleetMath.Capability.LAND, FleetMath.capabilityFor(9.9, false, 10));
        assertEquals(FleetMath.Capability.NAVAL, FleetMath.capabilityFor(10, false, 10));
        assertEquals(FleetMath.Capability.DUAL_SERVICE, FleetMath.capabilityFor(25, true, 10));
    }

    @Test void signingGatesByCapability() {
        assertFalse(FleetMath.canSignFleet(FleetMath.Capability.LAND));
        assertTrue(FleetMath.canSignFleet(FleetMath.Capability.NAVAL));
        assertTrue(FleetMath.canSignFleet(FleetMath.Capability.DUAL_SERVICE));
        assertFalse(FleetMath.canSignLand(FleetMath.Capability.NAVAL));
        assertTrue(FleetMath.canSignLand(FleetMath.Capability.DUAL_SERVICE));
    }

    @Test void oneContractBindsWholeRoster() {
        assertTrue(FleetMath.contractSlotFree(false));
        assertFalse(FleetMath.contractSlotFree(true));
    }

    @Test void blockadeNeedsDeclaredLawfulWar() {
        assertTrue(FleetMath.blockadeLegal(true, true));
        assertFalse(FleetMath.blockadeLegal(false, true));
        assertFalse(FleetMath.blockadeLegal(true, false));
    }

    @Test void warHostMajorityOnWater() {
        assertTrue(FleetMath.warHostLegalOnWater(40, 60));
        assertFalse(FleetMath.warHostLegalOnWater(50, 50)); // strictly below half
        assertFalse(FleetMath.warHostLegalOnWater(60, 40));
    }

    @Test void quoteSplitCrewPlusHull() {
        double[] both = FleetMath.quoteSplit(10, 5, 7, 2, 15);
        assertEquals(350.0, both[0]); assertEquals(210.0, both[1]); assertEquals(560.0, both[2]);
        double[] crewOnly = FleetMath.quoteSplit(10, 5, 7, 0, 15);
        assertEquals(0.0, crewOnly[1]); assertEquals(350.0, crewOnly[2]);
    }

    @Test void unpaidSailsHomeOnSecondMiss() {
        assertEquals("ACTIVE", FleetMath.payrollStateAfterMiss(0));
        assertEquals("WARNING", FleetMath.payrollStateAfterMiss(1));
        assertEquals("VOID", FleetMath.payrollStateAfterMiss(2));
        assertTrue(FleetMath.sailsHome("VOID"));
        assertFalse(FleetMath.sailsHome("WARNING"));
    }

    @Test void fleetContractParsing() {
        assertEquals(FleetMath.FleetContract.BLOCKADE_SERVICE, FleetMath.parseContract("blockade"));
        assertEquals(FleetMath.FleetContract.CONVOY_ESCORT_SEA, FleetMath.parseContract("convoy"));
        assertEquals(FleetMath.FleetContract.PORT_GUARD_AFLOAT, FleetMath.parseContract("portguard"));
        assertNull(FleetMath.parseContract("garrison"));
    }
}
