package com.argutus.npcs;

import com.argutus.npcs.store.IndustryData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * §57 (1.5.18) — /union: the player face of the labour unions.
 *
 *   /union          — the locals of your faction's towns
 *   /union info     — the same, with fund / arrears / state detail
 *   /union list     — every local on the server
 *   /union settle   — faction leaders settle their faction's
 *                     union arrears in full from the treasury
 *                     (NpcManager.unionSettleFor — the manual
 *                     counterpart of the Director's auto-settle,
 *                     under the same reserve-floor law)
 *
 * There is deliberately no company settle path: citizens are
 * never company-employed in this version, so no union local has
 * a company employer — /union settle says so plainly to company
 * owners instead of pretending a rail exists.
 */
public final class UnionCommands implements CommandExecutor, TabCompleter {

    private final NpcManager manager;
    private com.argutus.npcs.gui.UnionHub hub; // §67 (1.5.25): the GUI door (wired by ArgutusNpcs)

    public UnionCommands(NpcManager manager) { this.manager = manager; }

    public void setHub(com.argutus.npcs.gui.UnionHub hub) { this.hub = hub; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("§cUnions are a player-facing book — run this in game.");
            return true;
        }
        // §67 (1.5.25): bare /union opens the Unions panel (the house
        // pattern — /npc, /merc, /town all open their GUI bare);
        // /union info keeps the text book.
        if (args.length == 0 && hub != null) { hub.openUnions(p); return true; }
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "info" -> show(p, false);
            case "list" -> show(p, true);
            case "settle" -> {
                for (String line : manager.unionSettleFor(p)) p.sendMessage("§e" + line);
            }
            case "leaders" -> {
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) p.sendMessage("§7You are in no faction.");
                else manager.unionLeaderLines(f).forEach(p::sendMessage);
            }
            case "bargain", "lockout", "guild-entry" -> {
                if (args.length < 2) { p.sendMessage("§eUsage: /union " + sub + " <industry>"); break; }
                String err = manager.unionAct(p, sub, args[1], null);
                p.sendMessage(err == null ? "§aDone." : "§e" + err);
            }
            case "endorse" -> {
                if (args.length < 3) { p.sendMessage("§eUsage: /union endorse <industry> <gov>"); break; }
                String err = manager.unionAct(p, sub, args[1], args[2]);
                p.sendMessage(err == null ? "§aDone." : "§e" + err);
            }
            default -> p.sendMessage("§eUsage: /union [info|list|settle|leaders|bargain <industry>|endorse <industry> <gov>|lockout <industry>|guild-entry <industry>]");
        }
        return true;
    }

    private void show(Player p, boolean all) {
        var myFaction = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        boolean any = false;
        for (Map<String, Object> local : manager.town().unionLocals) {
            if ("SUPPRESSED".equals(IndustryData.localState(local))) continue; // a suppression marker is not a local
            String fid = String.valueOf(local.getOrDefault("factionId", ""));
            if (!all && (myFaction == null || !myFaction.id().toString().equals(fid))) continue;
            any = true;
            String townName = townNameOf(local);
            p.sendMessage("§6" + String.valueOf(local.getOrDefault("industry", "?")) + " union §7— " + townName
                    + " · " + IndustryData.localState(local)
                    + " · leader " + local.getOrDefault("leader-name", "(none yet)")
                    + " · members " + IndustryData.members(local).size()
                    + " · fund " + (long) Math.ceil(IndustryData.fund(local))
                    + (IndustryData.arrearsAmount(local) > 0
                            ? " · §carrears " + (long) Math.ceil(IndustryData.arrearsAmount(local))
                                    + " (" + IndustryData.arrearsDays(local) + "d)"
                            : " · §ano arrears")
                    + (IndustryData.contentDays(local) >= 7 ? " · §acontented (+10% output)" : ""));
        }
        if (!any) p.sendMessage(all
                ? "§7No union locals exist yet. Locals form at the daily cycle where the government allows and the workers have reason."
                : "§7No union locals in your faction's towns. /union list shows the server's.");
    }

    private String townNameOf(Map<String, Object> local) {
        String tid = String.valueOf(local.getOrDefault("townId", ""));
        String fid = String.valueOf(local.getOrDefault("factionId", ""));
        for (var t : manager.town().towns)
            if ((t.capital ? "" : t.id).equals(tid) && t.factionId.equals(fid)) return t.name;
        return tid.isBlank() ? "the capital" : tid;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("info", "list", "settle", "leaders", "bargain", "endorse", "lockout", "guild-entry"))
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        }
        return out;
    }
}
