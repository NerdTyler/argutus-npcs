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
            case "marry" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc marry <citizen name>"); break; }
                String err = manager.marry(p, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
                sender.sendMessage(err == null ? "§aMarried!" : "§c" + err);
            }
            case "heir" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc heir <citizen name>"); break; }
                String err = manager.designateHeir(p, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
                sender.sendMessage(err == null ? "§aHeir designated." : "§c" + err);
            }
            case "ambassador" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 4 && args[1].equalsIgnoreCase("appoint")) {
                    String err = manager.appointAmbassador(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                    sender.sendMessage(err == null ? "§aAmbassador appointed." : "§c" + err);
                } else if (args.length >= 3 && args[1].equalsIgnoreCase("expel")) {
                    String err = manager.expelAmbassador(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                    sender.sendMessage(err == null ? "§aAmbassador expelled." : "§c" + err);
                } else sender.sendMessage("Usage: /npc ambassador appoint <citizen> <faction> | expel <citizen>");
            }
            case "transfers" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 3 && args[1].equalsIgnoreCase("approve")) {
                    String err = manager.approveTransfer(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                    sender.sendMessage(err == null ? "§aTransfer approved." : "§c" + err);
                } else {
                    var t = manager.town().marriageTransfers;
                    sender.sendMessage(t.isEmpty() ? "No pending marriage transfers." : "Pending marriage transfers: " + t.size() + " — approve with /npc transfers approve <citizen name> (leader).");
                }
            }
            case "propose" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc propose <player>"); break; }
                String err = manager.proposePlayer(p, manager.plugin().getServer().getPlayerExact(args[1]));
                sender.sendMessage(err == null ? "§aProposal sent." : "§c" + err);
            }
            case "accept" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                String err = manager.acceptProposal(p);
                sender.sendMessage(err == null ? "§aMarried!" : "§c" + err);
            }
            case "divorce" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                String err = manager.divorcePlayer(p);
                sender.sendMessage(err == null ? "§aMarriage dissolved (the children's line is permanent)." : "§c" + err);
            }
            case "foster" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 3 && args[1].equalsIgnoreCase("approve")) {
                    String err = manager.approveFoster(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                    sender.sendMessage(err == null ? "§aFosterage accepted — the ward is your honored guest." : "§c" + err);
                } else if (args.length >= 4) {
                    String err = manager.fosterChild(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                    sender.sendMessage(err == null ? "§aFosterage offered." : "§c" + err);
                } else sender.sendMessage("Usage: /npc foster <child> <host faction> | /npc foster approve <child>");
            }
            case "heraldry" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var arms = manager.armsOf(p);
                if (arms.isEmpty()) { sender.sendMessage("Your line has no arms yet — marry or have a child to found the line."); break; }
                sender.sendMessage("§eArms of your line: §f" + com.argutus.npcs.logic.HeraldryMath.describe(arms) + " §7" + arms);
                if (args.length >= 2 && args[1].equalsIgnoreCase("shield")) {
                    try {
                        var shield = new org.bukkit.inventory.ItemStack(org.bukkit.Material.SHIELD);
                        var meta = (org.bukkit.inventory.meta.BlockStateMeta) shield.getItemMeta();
                        var banner = (org.bukkit.block.Banner) meta.getBlockState();
                        banner.setBaseColor(org.bukkit.DyeColor.valueOf(arms.get(0)));
                        for (int i = 1; i < arms.size(); i++) {
                            String[] parts = arms.get(i).split(":");
                            banner.addPattern(new org.bukkit.block.banner.Pattern(
                                    org.bukkit.DyeColor.valueOf(parts[0]),
                                    org.bukkit.block.banner.PatternType.valueOf(parts[1])));
                        }
                        banner.update(true);
                        meta.setBlockState(banner);
                        meta.setDisplayName("§eShield of the Line");
                        shield.setItemMeta(meta);
                        p.getInventory().addItem(shield);
                        sender.sendMessage("§aYour arms are on a shield.");
                    } catch (Exception e) { sender.sendMessage("§cCould not paint the shield: " + e.getMessage()); }
                }
            }
            case "dynasty" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var line = manager.dynastyLineForPlayer(p);
                if (line.isEmpty()) { sender.sendMessage("Your house has no line members in your faction yet."); break; }
                sender.sendMessage("§eYour house's order under your government's succession rules:");
                int n = 1;
                for (String id : line) {
                    var r = manager.recordById(id);
                    sender.sendMessage("§7" + (n++) + ". §f" + (r == null ? id : r.name()) + (r != null && r.playerLineage() ? " §e(of your line)" : ""));
                }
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
        s.sendMessage("/npc marry <citizen> — marry any adult NPC (they keep their job + become Ambassador); /npc heir <child> — designate your heir");
        s.sendMessage("/npc ambassador appoint <citizen> <faction> | expel <citizen> — the diplomatic service; /npc transfers — foreign-spouse approvals");
        s.sendMessage("/npc propose <player> · /npc accept · /npc divorce — player-player marriage; /npc dynasty — your house's line");
        s.sendMessage("/npc foster <child> <faction> · /npc foster approve <child> — fosterage; /npc heraldry [shield] — your line's arms");
        s.sendMessage("/npc road a|b — mark a road between two points (faction)");
        s.sendMessage("/npc info — counts; /npc daily — admin: run the 04:00 processing now");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "hire", "list", "road", "info", "daily", "gazette",
                "transport", "prisoners", "family", "requests", "health", "season",
                "marry", "heir", "ambassador", "transfers", "propose", "accept", "divorce", "dynasty", "foster", "heraldry");
        if (args.length == 2 && args[0].equalsIgnoreCase("hire")) {
            List<String> out = new ArrayList<>();
            for (NpcRole r : NpcRole.values()) out.add(r.name().toLowerCase());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("road")) return List.of("a", "b");
        return List.of();
    }
}
