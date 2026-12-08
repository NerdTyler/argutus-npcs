package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §87 (1.5.49, audit B2 / fix-list #4) — the designation-target seam.
 * The daily economy reads food/material per RECORD owner
 * (storeFor(ownerKeyOf(record))), so a chest designation must land
 * in the store of every owner the designator feeds. These pins hold
 * the resolution both surfaces (/npc store, hub Stores panel) share:
 * chests write the designator's own store AND his faction's; the
 * single-store fields keep the resolution their readers use.
 */
class StoreDesignationTest {

    private static final String PLAYER = "PLAYER:" + UUID.randomUUID();
    private static final String FACTION = "FACTION:" + UUID.randomUUID();

    // ------------------------------------------------ chest targets (the fix)

    @Test void soloPlayerDesignatesOnlyHisOwnStore() {
        assertEquals(List.of(PLAYER), StoreDesignation.chestTargets(PLAYER, null));
    }

    @Test void factionMemberDesignatesHisOwnStoreAndHisFactions() {
        // THE B2 FIX: the PLAYER store is a target even when the designator
        // is in a faction — his personal workers eat there. The FACTION
        // store stays a target, so the faction write is the one the old
        // code made and faction citizens are fed exactly as before.
        assertEquals(List.of(PLAYER, FACTION), StoreDesignation.chestTargets(PLAYER, FACTION));
    }

    @Test void chestTargetsNeverEmptyNeverDuplicated() {
        assertEquals(List.of(PLAYER), StoreDesignation.chestTargets(PLAYER, PLAYER), "same key twice collapses");
        assertEquals(List.of(PLAYER), StoreDesignation.chestTargets(PLAYER, ""), "blank faction key is no target");
        assertEquals(List.of(PLAYER), StoreDesignation.chestTargets(PLAYER, "  "));
        assertFalse(StoreDesignation.chestTargets(PLAYER, null).isEmpty());
    }

    // ------------------------------------------------ single-store fields (unchanged law)

    @Test void singleTargetKeepsThePreFixResolution() {
        // plot / prison / cancelMode readers resolve faction-if-in-faction
        // (faction projects; the prisoner holder key) — pinned unchanged.
        assertEquals(FACTION, StoreDesignation.singleTarget(PLAYER, FACTION));
        assertEquals(PLAYER, StoreDesignation.singleTarget(PLAYER, null));
        assertEquals(PLAYER, StoreDesignation.singleTarget(PLAYER, ""));
    }

    // ------------------------------------------------ confirmation naming

    @Test void chestNameNamesEveryStoreSet() {
        assertEquals("YOUR food chest", StoreDesignation.chestName("food", false));
        assertEquals("YOUR food chest and your FACTION's food chest", StoreDesignation.chestName("food", true));
        assertEquals("YOUR material chest", StoreDesignation.chestName("material", false));
        assertEquals("YOUR material chest and your FACTION's material chest", StoreDesignation.chestName("material", true));
    }

    @Test void possessiveNamesTheSingleStore() {
        assertEquals("YOUR", StoreDesignation.possessive(false));
        assertEquals("your FACTION's", StoreDesignation.possessive(true));
    }
}
