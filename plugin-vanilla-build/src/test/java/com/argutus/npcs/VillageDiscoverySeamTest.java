package com.argutus.npcs;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §64.10 (1.5.37) wiring pins: discovery lives on its own
 * triggers, split from the day-watermarked daily beat.
 * VillageManager exposes the watermark-free discovery surfaces
 * both interface legs (events + the minute sweep) call, the
 * daily beat still exists for the daily duties, and NpcManager
 * carries an @EventHandler for every arrival shape — join
 * (a player in a village at login registers it), movement,
 * teleport, respawn.
 */
class VillageDiscoverySeamTest {

    @Test void managerDiscoverySurfacesExist() throws Exception {
        VillageManager.class.getMethod("discoverForPlayer", Player.class);
        VillageManager.class.getMethod("discoverAt", Player.class, Location.class);
        VillageManager.class.getMethod("discoverAllPlayers");
        // The daily beat survives the split — it just no longer carries discovery.
        VillageManager.class.getMethod("dailyVillages");
        // Registration itself is untouched shipped law.
        VillageManager.class.getMethod("registerVillage",
                org.bukkit.World.class, int.class, int.class,
                com.argutus.npcs.build.SiteSurvey.VillageScan.class, String.class);
    }

    @Test void npcManagerListensForEveryArrivalShape() {
        Set<String> handled = new HashSet<>();
        for (Method m : NpcManager.class.getDeclaredMethods()) {
            if (!m.isAnnotationPresent(EventHandler.class)) continue;
            for (Class<?> pt : m.getParameterTypes()) handled.add(pt.getName());
        }
        assertTrue(handled.contains("org.bukkit.event.player.PlayerJoinEvent"),
                "join: a player standing in a village at login registers it");
        assertTrue(handled.contains("org.bukkit.event.player.PlayerMoveEvent"),
                "move: the walk-in itself");
        assertTrue(handled.contains("org.bukkit.event.player.PlayerTeleportEvent"),
                "teleport: arrivals without a move event");
        assertTrue(handled.contains("org.bukkit.event.player.PlayerRespawnEvent"),
                "respawn: a village bed is an arrival too");
    }
}
