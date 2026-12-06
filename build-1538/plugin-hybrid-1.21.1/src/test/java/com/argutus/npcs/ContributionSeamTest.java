package com.argutus.npcs;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §72 (1.5.34) seam + parity pins: the manager surfaces both
 * interface legs call (§67 law — /town donate and the TownHub
 * Donate action run the one donatePlayer path; /town info and
 * the TownHub detail read the one contributionRollLines
 * provider), the goods-rail booking paths the chest listener
 * calls, and the listener's fail-closed registration list —
 * InventoryMoveItemEvent is NEVER read, so hoppers and
 * no-player flows credit nothing by construction.
 */
class ContributionSeamTest {

    @Test void managerContributionSurfacesExist() throws Exception {
        assertEquals(String.class, NpcManager.class.getMethod("donatePlayer",
                Player.class, com.argutus.npcs.model.Town.class, double.class).getReturnType());
        NpcManager.class.getMethod("contributionRollLines", UUID.class);
        NpcManager.class.getMethod("loyaltyBonusDaily");
        NpcManager.class.getMethod("recordGoodsDeposit", Player.class, com.argutus.npcs.model.Town.class, String.class, int.class);
        NpcManager.class.getMethod("recordGoodsWithdrawal", Player.class, com.argutus.npcs.model.Town.class, String.class, int.class);
    }

    @Test void listenerReadsClicksAndDragsOnlyNeverItemMoves() {
        boolean readsMove = false;
        boolean readsClick = false;
        boolean readsDrag = false;
        for (Method m : ContributionChestListener.class.getDeclaredMethods()) {
            for (Class<?> pt : m.getParameterTypes()) {
                if (pt.getName().equals("org.bukkit.event.inventory.InventoryMoveItemEvent")) readsMove = true;
                if (pt.getName().equals("org.bukkit.event.inventory.InventoryClickEvent")) readsClick = true;
                if (pt.getName().equals("org.bukkit.event.inventory.InventoryDragEvent")) readsDrag = true;
            }
        }
        assertFalse(readsMove, "hopper/no-player flows must credit nothing — the move event is never read");
        assertTrue(readsClick);
        assertTrue(readsDrag);
    }
}
