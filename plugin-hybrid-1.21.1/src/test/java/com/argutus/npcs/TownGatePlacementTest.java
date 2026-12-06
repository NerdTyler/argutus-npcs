package com.argutus.npcs;

import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.model.Town;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * §67 addendum 7 (1.5.32, audit-fix NEW-B) — gate PLACEMENT pins:
 * renameTown/dissolveTown judge the faction-leader rule inside
 * TownManager (the FA-2 placement setTownAi/setMandateCap use),
 * so both write paths carry the actor's UUID and NO ungated
 * overload survives for a future caller to inherit. Reflection
 * pins in the SeamSurfaceTest style: the gated shapes exist
 * exactly, the pre-1.5.32 shapes are gone.
 */
class TownGatePlacementTest {

    @Test
    void renameTownCarriesTheActorAndReturnsTheRefusal() throws Exception {
        var m = TownManager.class.getMethod("renameTown",
                Town.class, FactionsHook.FactionInfo.class, UUID.class, String.class, String.class);
        assertEquals(String.class, m.getReturnType());
    }

    @Test
    void dissolveTownCarriesTheActorAndReturnsTheRefusal() throws Exception {
        var m = TownManager.class.getMethod("dissolveTown",
                Town.class, FactionsHook.FactionInfo.class, UUID.class, String.class);
        assertEquals(String.class, m.getReturnType());
    }

    @Test
    void noUngatedRenameOrDissolveOverloadSurvives() {
        assertThrows(NoSuchMethodException.class, () -> TownManager.class.getMethod("renameTown",
                Town.class, FactionsHook.FactionInfo.class, String.class, String.class));
        assertThrows(NoSuchMethodException.class, () -> TownManager.class.getMethod("dissolveTown",
                Town.class, String.class));
    }
}
