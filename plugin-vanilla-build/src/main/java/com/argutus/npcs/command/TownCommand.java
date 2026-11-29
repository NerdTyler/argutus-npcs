package com.argutus.npcs.command;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.TownManager;
import com.argutus.npcs.gui.TownHub;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.Town;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * /town — text parity for the Towns panel (SPEC §36.5). Founding is
 * the dispatch surface too: a contiguous site founds at once, a far
 * site dispatches the guard-escorted exploration party (§36.3).
 * Found/dissolve are two-step confirms (run, read, run again).
 */
public final class TownCommand implements CommandExecutor, TabCompleter {
    private final TownHub hub;
    private final NpcManager manager;
    private final TownManager towns;
    private final Map<UUID, String> pending = new HashMap<>(); // player -> "found:<name>" / "dissolve:<townId>"

    public TownCommand(TownHub hub, NpcManager manager) {
        this.hub = hub;
        this.manager = manager;
        this.towns = manager.towns();
    }

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player p) hub.openTowns(p);
            else listAll(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "help" -> help(sender);
            case "list" -> {
                if (sender instanceof Player p) {
                    var f = factionOf(p);
                    if (f == null) { listAll(sender); return true; }
                    sender.sendMessage("§eTowns of " + f.name() + " §7(government: " + f.governmentId() + " → "
                            + towns.selectionMode(f).name().toLowerCase() + "):");
                    for (Town t : towns.townsOf(f.id())) sender.sendMessage(townLine(t, f));
                } else listAll(sender);
            }
            case "info" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : towns.townById(towns.playerTownId(f.id(), p.getUniqueId()));
                if (t == null) { sender.sendMessage("No such town. /town list shows them."); return true; }
                sender.sendMessage("§e" + t.name + " §7— " + f.name());
                sender.sendMessage("§7Tier: §f" + towns.townTier(t) + " §7· citizens §f" + towns.citizensOfTown(t).size()
                        + " §7· center §f" + (t.centerRef.isBlank() ? "unmarked" : t.centerRef));
                sender.sendMessage("§7Mayor: §f" + towns.mayorLine(t, f));
                sender.sendMessage("§7Director mandate: §f" + towns.directorFor(t).mandate + " §7(cap " + t.mandateCap + ")"
                        + " §7· election: §f" + (t.electionOpen ? "OPEN until day " + t.electionCloseDay : "term ends day " + t.termEndDay));
                var store = towns.storeFor(t);
                sender.sendMessage("§7Stores: material §f" + store.getOrDefault("material", "—") + " §7· food §f"
                        + store.getOrDefault("food", "—") + " §7· plot §f" + store.getOrDefault("plot", "—"));
                // §41 (1.5.6): the faction's Roll of Honour (donors are faction-wide, not per-town).
                List<String> roll = manager.donorRollLines(f.id());
                if (!roll.isEmpty()) {
                    sender.sendMessage("§7Roll of Honour:");
                    roll.stream().limit(10).forEach(line -> sender.sendMessage("§f" + line));
                    if (roll.size() > 10) sender.sendMessage("§7…and " + (roll.size() - 10) + " more");
                }
            }
            case "found" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (!towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader founds towns (v1)."); return true; }
                String name = args.length > 1 ? joinFrom(args, 1) : "";
                String key = "found:" + name.toLowerCase();
                if (!key.equals(pending.get(p.getUniqueId()))) {
                    pending.put(p.getUniqueId(), key);
                    Town origin = towns.townForHire(f, p.getLocation());
                    boolean party = towns.siteNeedsParty(f, p.getLocation());
                    sender.sendMessage("§eFounding at your position — charter §f"
                            + (long) manager.plugin().getConfig().getDouble("towns.charter-cost", 500) + " §efrom the treasury.");
                    sender.sendMessage(party
                            ? "§eNon-contiguous site: an exploration party leaves " + origin.name + " — "
                              + towns.guardsOfTown(origin).size() + " guards assigned there, minimum "
                              + manager.plugin().getConfig().getInt("towns.exploration.min-guards", 2) + ". The charter is spent either way."
                            : "§eContiguous site: founded at once, settlers move from " + origin.name + ".");
                    sender.sendMessage("§eRun /town found" + (name.isBlank() ? "" : " " + name) + " again to confirm.");
                    return true;
                }
                pending.remove(p.getUniqueId());
                Town origin = towns.townForHire(f, p.getLocation());
                String err = towns.dispatchFounding(f, origin, p.getLocation(), name, p.getName());
                sender.sendMessage(err == null ? "§aDone. /town list shows the result." : "§c" + err);
            }
            case "dissolve" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader dissolves towns."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : null;
                if (t == null) { sender.sendMessage("Usage: /town dissolve <town>"); return true; }
                String key = "dissolve:" + t.id;
                if (!key.equals(pending.get(p.getUniqueId()))) {
                    pending.put(p.getUniqueId(), key);
                    sender.sendMessage("§eDissolve " + t.name + "? Its citizens return to the capital; the charter is not refunded. Run it again to confirm.");
                    return true;
                }
                pending.remove(p.getUniqueId());
                String err = towns.dissolveTown(t, p.getName());
                sender.sendMessage(err == null ? "§a" + t.name + " dissolved." : "§c" + err);
            }
            case "join" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : null;
                if (t == null) { sender.sendMessage("Usage: /town join <town>"); return true; }
                towns.setPlayerTown(f.id(), p.getUniqueId(), t);
                manager.save();
                sender.sendMessage("§aYou now live in " + t.name + " — hiring, candidacy and your vote follow.");
            }
            case "assign" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town assign <npc name> <town>"); return true; }
                Town dest = towns.townByName(f.id(), args[args.length - 1]);
                String npcName = joinFrom(args, 1, args.length - 1);
                NpcRecord r = null;
                for (NpcRecord c : manager.records())
                    if (c.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && c.ownerId().equals(f.id().toString())
                            && c.name().equalsIgnoreCase(npcName)) { r = c; break; }
                if (r == null || dest == null) { sender.sendMessage("No such citizen or town. Usage: /town assign <npc name> <town>"); return true; }
                Town src = towns.townById(TownManager.effectiveTownId(r));
                if (!towns.isLeader(f, p.getUniqueId()) && !towns.isMayor(src, p.getUniqueId()) && !towns.isMayor(dest, p.getUniqueId())) {
                    sender.sendMessage("Only the leader or a mayor of either town reassigns citizens."); return true;
                }
                towns.relocateToTown(r, dest);
                manager.save();
                sender.sendMessage("§a" + r.name() + " reassigned to " + dest.name + ".");
            }
            case "mayor" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : towns.townById(towns.playerTownId(f.id(), p.getUniqueId()));
                if (t == null) { sender.sendMessage("No such town."); return true; }
                sender.sendMessage("§e" + t.name + " §7— mayor: §f" + towns.mayorLine(t, f)
                        + " §7(seats by " + towns.selectionMode(f).name().toLowerCase() + ")");
            }
            case "appoint" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader appoints mayors."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town appoint <town> <player or citizen name>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String who = joinFrom(args, 2);
                String key = null;
                var member = manager.factions().playerMembers(f.id()).keySet().stream()
                        .filter(u -> who.equalsIgnoreCase(org.bukkit.Bukkit.getOfflinePlayer(u).getName())).findFirst().orElse(null);
                if (member != null) key = "P:" + member;
                else for (NpcRecord c : towns.citizensOfTown(t)) if (c.name().equalsIgnoreCase(who)) { key = "N:" + c.id(); break; }
                if (key == null) { sender.sendMessage("No such candidate in " + t.name + "."); return true; }
                String err = towns.appointMayor(t, f, key, p.getName());
                sender.sendMessage(err == null ? "§a" + t.mayorName + " is mayor of " + t.name + "." : "§c" + err);
            }
            case "dismiss" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader dismisses mayors."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : null;
                if (t == null) { sender.sendMessage("Usage: /town dismiss <town>"); return true; }
                String err = towns.dismissMayor(t, f, p.getName());
                sender.sendMessage(err == null ? "§aSeat vacated in " + t.name + "." : "§c" + err);
            }
            case "candidates" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                Town t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : towns.townById(towns.playerTownId(f.id(), p.getUniqueId()));
                if (t == null) { sender.sendMessage("No such town."); return true; }
                var mode = towns.selectionMode(f);
                if (mode == TownMath.SelectionMode.ELECTION) {
                    sender.sendMessage("§eCandidates for " + t.name + ":");
                    for (String k : towns.candidateKeys(t, f)) sender.sendMessage("§7- " + towns.candidateName(k));
                } else if (mode == TownMath.SelectionMode.APPOINTMENT) {
                    sender.sendMessage("§eAppointment pool for " + t.name + " §7(leader appoints with /town appoint):");
                    for (NpcRecord c : towns.citizensOfTown(t)) sender.sendMessage("§7- " + c.name() + " (citizen, level " + c.level() + ")");
                    for (UUID u : manager.factions().playerMembers(f.id()).keySet())
                        if (towns.playerTownId(f.id(), u).equals(t.id))
                            sender.sendMessage("§7- " + towns.candidateName("P:" + u) + " (player)");
                } else sender.sendMessage(t.name + " seats its mayor by " + mode.name().toLowerCase() + " — no candidate list.");
            }
            case "vote" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town vote <town> <candidate name>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String err = towns.castVote(t, f, p, joinFrom(args, 2));
                sender.sendMessage(err == null ? "§aVote cast in " + t.name + "." : "§c" + err);
            }
            case "mandate" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town mandate <town> <ADVISOR|STEWARD|VICEROY>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                if (!towns.canManage(t, f, p.getUniqueId())) { sender.sendMessage("Only the town's mayor or the faction leader sets its mandate."); return true; }
                String err = towns.setTownMandate(t, args[2]);
                sender.sendMessage(err == null ? "§a" + t.name + "'s Director mandate: " + towns.directorFor(t).mandate + "." : "§c" + err);
            }
            case "mandatecap" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader sets mandate caps."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town mandatecap <town> <ADVISOR|STEWARD|VICEROY>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String err = towns.setMandateCap(t, args[2]);
                sender.sendMessage(err == null ? "§a" + t.name + "'s mandate cap: " + t.mandateCap + "." : "§c" + err);
            }
            default -> help(sender);
        }
        return true;
    }

    private String townLine(Town t, FactionsHook.FactionInfo f) {
        return "§7- §e" + t.name + " §7· " + towns.townTier(t) + " · citizens " + towns.citizensOfTown(t).size()
                + " · mayor: §f" + towns.mayorLine(t, f) + (t.capital ? " §8(capital)" : "");
    }

    private void listAll(CommandSender sender) {
        sender.sendMessage("§eAll towns (read-only):");
        for (Town t : manager.town().towns) {
            if (t.dissolved) continue;
            var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
            sender.sendMessage(townLine(t, f) + " §7· " + (f != null ? f.name() : t.factionId));
        }
    }

    private static String joinFrom(String[] args, int from) { return joinFrom(args, from, args.length); }

    private static String joinFrom(String[] args, int from, int to) {
        return String.join(" ", Arrays.copyOfRange(args, from, Math.min(to, args.length)));
    }

    private void help(CommandSender sender) {
        sender.sendMessage("§e/town §7— multiple towns per faction (§36). No args opens the Towns panel.");
        sender.sendMessage("§7/town list · /town info <town> · /town join <town>");
        sender.sendMessage("§7/town found [name] §7(leader; two-step — far sites dispatch a guard-escorted party)");
        sender.sendMessage("§7/town dissolve <town> §7(leader; two-step)");
        sender.sendMessage("§7/town assign <npc name> <town> §7(leader / either town's mayor)");
        sender.sendMessage("§7/town mayor <town> · /town candidates <town>");
        sender.sendMessage("§7/town appoint <town> <name> · /town dismiss <town> §7(leader; appointment governments)");
        sender.sendMessage("§7/town vote <town> <candidate> §7(during an open election window)");
        sender.sendMessage("§7/town mandate <town> <level> §7(mayor/leader, up to the cap) · /town mandatecap <town> <level> §7(leader)");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "list", "info", "found", "dissolve", "join", "assign", "mayor",
                "appoint", "dismiss", "candidates", "vote", "mandate", "mandatecap");
        return List.of();
    }
}
