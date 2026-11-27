package com.argutus.npcs;

import com.argutus.npcs.command.NpcCommand;
import com.argutus.npcs.gui.NpcHub;
import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.FaithHook;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * ArgutusNpcs 1.0.0 — an OPTIONAL ADDON for ArgutusFactions (SPEC §1.1).
 * Separate jar, softdepends on ArgutusFactions / ArgutusCompanies /
 * ArgutusCore / Vault and degrades gracefully: no Factions -> the
 * faction-dependent systems stay off with a console note; no Companies
 * -> no NPC companies or contracts; no Core -> only its integrations
 * drop. Factions itself is never modified.
 */
public final class ArgutusNpcs extends JavaPlugin {
    private NpcManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        boolean citizens = getConfig().getBoolean("modules.citizens.enabled", false);
        boolean workers = getConfig().getBoolean("modules.workers.enabled", false);
        FactionsHook factions = new FactionsHook(getLogger());
        CompaniesHook companies = new CompaniesHook(getLogger());
        FaithHook faith = new FaithHook(getLogger());
        boolean fOk = factions.available();
        boolean cOk = companies.available();
        boolean faithOk = faith.available();
        manager = new NpcManager(this, factions, companies, faith);
        manager.enable();
        NpcHub hub = new NpcHub(manager);
        getServer().getPluginManager().registerEvents(hub, this);
        NpcCommand cmd = new NpcCommand(hub, manager);
        if (getCommand("npc") != null) {
            getCommand("npc").setExecutor(cmd);
            getCommand("npc").setTabCompleter(cmd);
        }
        if (getCommand("gazette") != null) {
            getCommand("gazette").setExecutor((sender, command, label, args) -> cmd.onCommand(sender, command, label, new String[]{"gazette"}));
        }
        getLogger().info("ArgutusNpcs enabled - citizens=" + citizens + ", workers=" + workers
                + ", factionsHook=" + fOk + ", companiesHook=" + cOk + ", faithHook=" + faithOk
                + ", npcCompanies=" + (cOk && fOk) + ", townBuilding=" + fOk
                + ". NPC_EVENT theater lines active for the MC Bridge.");
        if (!fOk) {
            getLogger().warning("ArgutusNpcs running WITHOUT ArgutusFactions: citizens/workers tied to "
                    + "claims, governments and treasuries are disabled; player-owned workers only.");
        }
    }

    @Override
    public void onDisable() {
        if (manager != null) manager.disable();
    }
}
