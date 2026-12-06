package com.argutus.npcs.hook;

import org.junit.jupiter.api.Test;

import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §39 (1.5.4) sub-seam state surfaces: before any resolution attempt
 * (no Bukkit server in tests), every new sub-seam reads as neither
 * connected nor hard-failed — i.e. PENDING, so the retry driver will
 * drive it — and the driver adapters report the same. This pins the
 * MED-3/MED-4/LOW-1/MED-5 contract that a sub-seam can never be born
 * latched in either direction.
 */
class SubSeamStateTest {

    private static Logger log() { return Logger.getAnonymousLogger(); }

    @Test void factionsSubSeamsStartPending() {
        FactionsHook f = new FactionsHook(log());
        assertFalse(f.wave2Connected());
        assertFalse(f.wave2HardFailed());
        assertFalse(f.wave2MilitaryConnected());
        assertFalse(f.wave2MilitaryHardFailed());
        assertFalse(f.traditionSeamConnected());
        assertFalse(f.traditionSeamHardFailed());
    }

    @Test void factionsSubSeamsAdapterStartsPending() {
        FactionsSubSeams adapter = new FactionsSubSeams(new FactionsHook(log()));
        assertEquals("ArgutusFactions-SubSeams", adapter.hookName());
        assertFalse(adapter.isConnected());
        assertFalse(adapter.isHardFailed());
    }

    @Test void crownPretenderSeamStartsPending() {
        CrownHook c = new CrownHook(log());
        assertFalse(c.pretenderConnected());
        assertFalse(c.pretenderHardFailed());
        CrownSubSeams adapter = new CrownSubSeams(c);
        assertEquals("ArgutusCrown-Pretender", adapter.hookName());
        assertFalse(adapter.isConnected());
        assertFalse(adapter.isHardFailed());
    }

    @Test void vaultEconomyHookStartsPendingAndNeverHardFails() {
        VaultEconomyHook v = new VaultEconomyHook(log());
        assertEquals("Vault-Economy", v.hookName());
        assertFalse(v.isConnected());
        assertFalse(v.isHardFailed());
    }
}
