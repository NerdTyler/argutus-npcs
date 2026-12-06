package com.argutus.npcs.hook;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;

import java.util.logging.Logger;

/**
 * §39 (1.5.4, audit MED-5) — the Vault economy seam, converted to
 * the §34 RetryableHook discipline. Pre-1.5.4 NpcManager.enable()
 * resolved the economy exactly once (Vault present AND an Economy
 * registration existing at that instant) and never again, so a
 * provider that registered seconds later left player-owner wage
 * withdrawals, death bounties and the MercenaryManager Vault paths
 * dead for the whole session.
 *
 * Semantics: a missing Vault plugin or a missing Economy
 * registration is TRANSIENT and never cached — economy() re-resolves
 * on every call until a provider registers, and the hook retry
 * driver (this hook is in NpcManager.retryableHooks()) actively
 * re-attempts it after enable so dependent paths refresh without
 * waiting for a use site. A successful resolution is cached (Vault
 * providers do not unregister mid-session in this stack). There is
 * no hard-failure state: nothing here is a reflective signature
 * probe, so isHardFailed() is always false and the driver simply
 * exhausts its budget while use-site resolution keeps working.
 */
public final class VaultEconomyHook implements RetryableHook {

    private final Logger logger;
    private Economy economy;
    private boolean vaultAbsentWarned;
    private boolean providerPendingWarned;

    public VaultEconomyHook(Logger logger) { this.logger = logger; }

    /** The live economy, re-resolving on use until a provider registers; null while none has. */
    public Economy economy() {
        if (economy != null) return economy;
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            if (!vaultAbsentWarned) {
                vaultAbsentWarned = true;
                logger.info("Vault not present (yet) - player-wallet NPC paths are OFF until an economy registers.");
            }
            return null;
        }
        var rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null || rsp.getProvider() == null) {
            if (!providerPendingWarned) {
                providerPendingWarned = true;
                logger.info("Vault present but no Economy provider registered yet - economy hook will retry.");
            }
            return null;
        }
        economy = rsp.getProvider();
        logger.info("Vault economy hooked - player-wallet NPC paths live (" + economy.getName() + ").");
        return economy;
    }

    @Override public String hookName() { return "Vault-Economy"; }
    @Override public boolean attemptConnect() { return economy() != null; }
    @Override public boolean isConnected() { return economy != null; }
    @Override public boolean isHardFailed() { return false; }
}
