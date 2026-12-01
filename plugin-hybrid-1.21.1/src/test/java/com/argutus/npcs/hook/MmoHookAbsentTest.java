package com.argutus.npcs.hook;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** §M (1.5.36, N-1): the MmoHook is fail-soft with NO server and NO module — every seam reads false, nothing throws. */
class MmoHookAbsentTest {

    @Test void absentModuleReadsFalseEverywhere() {
        MmoHook hook = new MmoHook(Logger.getLogger("test"));
        assertFalse(hook.available());
        assertFalse(hook.isConnected());
        assertFalse(hook.isHardFailed());
        assertFalse(hook.questPostingAllowed(UUID.randomUUID(), "TOWN", 100));
        assertFalse(hook.registerQuest("C1", UUID.randomUUID(), UUID.randomUUID(), "TOWN", null, Map.of()));
        assertFalse(hook.questFamilyKnown("C1"));
        assertFalse(hook.encounterSourceExists("boss-1"));
        assertFalse(hook.encounterSourceExists(""));
        assertFalse(hook.encounterSourceExists(null));
    }
}
