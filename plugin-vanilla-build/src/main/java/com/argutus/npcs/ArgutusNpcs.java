package com.argutus.npcs;

import com.argutus.npcs.command.MercCommand;
import com.argutus.npcs.command.NpcCommand;
import com.argutus.npcs.command.TownCommand;
import com.argutus.npcs.gui.MercenaryHub;
import com.argutus.npcs.gui.NpcHub;
import com.argutus.npcs.gui.TownHub;
import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.FaithHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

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
    private MercenaryHub mercenaryHub;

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
        // §29 mercenaries: the board's GUI home + /merc parity + Factions' /f mercenary door target.
        mercenaryHub = new MercenaryHub(manager);
        mercenaryHub.setBackToHub(hub::openHub);
        getServer().getPluginManager().registerEvents(mercenaryHub, this);
        manager.mercenary().setBoardOpener(mercenaryHub::openBoard);
        MercCommand mercCmd = new MercCommand(mercenaryHub, manager);
        if (getCommand("merc") != null) {
            getCommand("merc").setExecutor(mercCmd);
            getCommand("merc").setTabCompleter(mercCmd);
        }
        // §36 (1.5.0) multiple towns: the Towns panel + /town parity, hub button at slot 43.
        TownHub townHub = new TownHub(manager);
        townHub.setBackToHub(hub::openHub);
        hub.setTownHub(townHub);
        getServer().getPluginManager().registerEvents(townHub, this);
        TownCommand townCmd = new TownCommand(townHub, manager);
        if (getCommand("town") != null) {
            getCommand("town").setExecutor(townCmd);
            getCommand("town").setTabCompleter(townCmd);
        }
        getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler public void onJoin(PlayerJoinEvent e) {
                getServer().getScheduler().runTaskLater(ArgutusNpcs.this, () -> {
                    for (String line : manager.mercenary().loginNotices(e.getPlayer())) e.getPlayer().sendMessage(line);
                }, 40L);
            }
        }, this);
        getServer().getScheduler().runTaskLater(this, () -> manager.mercenary().seedBandsIfNeeded(), 240L);
        getLogger().info("ArgutusNpcs enabled - citizens=" + citizens + ", workers=" + workers
                + ", factionsHook=" + fOk + ", companiesHook=" + cOk + ", faithHook=" + faithOk
                + ", coreHook=" + manager.core().available()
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

    public NpcManager manager() { return manager; }

    // ---------------------------------------------------------- public API for sibling plugins

    /**
     * The mercenary board door Factions' hook/NpcsHook calls reflectively
     * (/f mercenary, Factions 1.5.0): opens the §29.4 board for the player.
     * Method name + signature are the contract — do not rename.
     */
    public void openMercenaryBoard(Player player) {
        if (manager != null) manager.mercenary().openBoard(player);
    }

    /**
     * Citizen posting counts for Factions' expected-defenders math
     * (Factions 1.5.0 named remainder #1, closed NPCs-side): mercenary
     * citizens posted at a claim under live GARRISON contracts for the
     * faction. Factions' MilitaryRuntime citizen stub reads this shape.
     */
    public int citizenDefendersAt(UUID factionId, String claimKey) {
        return manager == null ? 0 : manager.mercenary().citizenDefendersAt(factionId, claimKey);
    }

    /** Citizen population of a faction (all citizen records it employs, band soldiers excluded — they are citizens of nowhere). */
    public int citizenPopulationOf(UUID factionId) {
        if (manager == null || factionId == null) return 0;
        int n = 0;
        for (var r : manager.records())
            if (r.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && r.ownerId().equals(factionId.toString())
                    && r.state() != com.argutus.npcs.model.NpcState.DEAD && r.state() != com.argutus.npcs.model.NpcState.QUIT) n++;
        return n;
    }
}
