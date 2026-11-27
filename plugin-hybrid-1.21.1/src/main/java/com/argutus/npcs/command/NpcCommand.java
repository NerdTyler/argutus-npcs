package com.argutus.npcs.command;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.gui.NpcHub;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import org.bukkit.Location;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** /npc — GUI-first (players), commands underneath; console-safe help for RCON smoke tests. */
public final class NpcCommand implements CommandExecutor, TabCompleter {
    private final NpcHub hub;
    private final NpcManager manager;
    private final Map<UUID, Location> roadA = new HashMap<>();

    public NpcCommand(NpcHub hub, NpcManager manager) { this.hub = hub; this.manager = manager; }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player p) hub.openHub(p);
            else help(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "help" -> help(sender);
            case "gazette" -> {
                // On-demand only (SPEC §24.1): compiled when asked, never auto-posted, never bridged.
                if (sender instanceof Player p) hub.openGazette(p);
                else {
                    var lines = manager.gazetteLines(null, true);
                    sender.sendMessage("Argutus Gazette — server edition (latest " + Math.min(15, lines.size()) + "):");
                    lines.stream().limit(15).forEach(sender::sendMessage);
                }
            }
            case "hire" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc hire <role> (citizen roles: resident, banker, broker, shopkeeper)"); return true; }
                NpcRole role;
                try { role = NpcRole.valueOf(args[1].toUpperCase()); }
                catch (IllegalArgumentException e) { sender.sendMessage("Unknown role: " + args[1]); return true; }
                NpcKind kind = role.isWorkerRole() ? NpcKind.WORKER : NpcKind.CITIZEN;
                String err = manager.hire(p, kind, role);
                sender.sendMessage(err == null ? "Hired! Manage them in /npc." : err);
            }
            case "list" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                for (NpcRecord r : manager.records()) {
                    sender.sendMessage(r.name() + " — " + r.kind() + " " + r.role() + " · " + r.state()
                            + " · purse " + (long) r.purseBalance() + " · owner " + r.ownerType());
                }
            }
            case "road" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc road a (mark start), /npc road b (build to here)"); return true; }
                if (args[1].equalsIgnoreCase("a")) {
                    roadA.put(p.getUniqueId(), p.getLocation());
                    sender.sendMessage("Road start marked. Stand at the end and use /npc road b.");
                } else if (args[1].equalsIgnoreCase("b")) {
                    Location a = roadA.remove(p.getUniqueId());
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    if (a == null) { sender.sendMessage("Mark the start first: /npc road a"); return true; }
                    if (f == null) { sender.sendMessage("Roads belong to factions."); return true; }
                    var proj = manager.build().startRoad(f, a, p.getLocation());
                    sender.sendMessage(proj == null ? "Could not start that road." : "Road project started — builders will lay it from the material chest.");
                }
            }
            case "daily" -> {
                if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("Admin only."); return true; }
                String today = LocalDate.now(ZoneId.of(manager.plugin().getConfig().getString("timezone", "America/Detroit"))).toString();
                manager.runDaily(today);
                sender.sendMessage("Daily NPC processing run for " + today + ".");
            }
            case "transport" -> { if (sender instanceof Player p) hub.openTransport(p); else sender.sendMessage("Players only."); }
            case "prisoners" -> { if (sender instanceof Player p) hub.openPrisoners(p); else sender.sendMessage("Players only."); }
            case "family" -> { if (sender instanceof Player p) hub.openFamily(p); else sender.sendMessage("Players only."); }
            case "requests" -> { if (sender instanceof Player p) hub.openRequests(p); else sender.sendMessage("Players only."); }
            case "health" -> { if (sender instanceof Player p) hub.openHealth(p); else sender.sendMessage("Players only."); }
            case "season" -> sender.sendMessage(manager.seasonLine());
            case "info" -> {
                sender.sendMessage("ArgutusNpcs " + manager.plugin().getDescription().getVersion()
                        + " — records: " + manager.records().size()
                        + ", NPC companies: " + manager.town().npcCompanies.size()
                        + ", projects: " + manager.town().projects.size()
                        + ", roads: " + manager.town().roads.size()
                        + ", routes: " + manager.town().routes.size()
                        + ", ships: " + manager.town().ships.size()
                        + ", prisoners: " + manager.town().prisoners.size()
                        + ", day: " + manager.town().dayIndex + ", " + manager.seasonLine());
            }
            default -> help(sender);
        }
        return true;
    }

    private void help(CommandSender s) {
        s.sendMessage("ArgutusNpcs — citizens & workers addon for ArgutusFactions");
        s.sendMessage("/npc — open the GUI hub (hire, payroll, standing, town, stores)");
        s.sendMessage("/npc hire <role> — hire directly (farmer, woodcutter, fisher, miner, digger, guard, hauler, builder, resident, banker, broker, shopkeeper)");
        s.sendMessage("/npc list — your NPCs at a glance");
        s.sendMessage("/npc transport|prisoners|family|requests|health — the v1.1 panels (also in the hub)");
        s.sendMessage("/npc season — current season state");
        s.sendMessage("/npc road a|b — mark a road between two points (faction)");
        s.sendMessage("/npc info — counts; /npc daily — admin: run the 04:00 processing now");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "hire", "list", "road", "info", "daily", "gazette",
                "transport", "prisoners", "family", "requests", "health", "season");
        if (args.length == 2 && args[0].equalsIgnoreCase("hire")) {
            List<String> out = new ArrayList<>();
            for (NpcRole r : NpcRole.values()) out.add(r.name().toLowerCase());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("road")) return List.of("a", "b");
        return List.of();
    }
}
