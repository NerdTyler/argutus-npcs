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
    private final Map<UUID, String> pendingRelease = new HashMap<>(); // §38: player -> record id awaiting the confirming run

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
                            + " · purse " + (long) r.purseBalance() + " · owner " + r.ownerType()
                            // §41 (1.5.6): donor provenance, on gifted citizens only.
                            + (r.giftedByName().isBlank() ? "" : " · gifted by " + r.giftedByName()));
                }
            }
            case "release" -> {
                // §38: release YOUR worker to YOUR faction as a citizen — two-step confirm (run, read, run again), PERMANENT.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc release <name> — release YOUR worker to YOUR faction as a citizen. PERMANENT (§38)."); return true; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                NpcRecord r = manager.findForRelease(p, name);
                if (r == null) { sender.sendMessage("No NPC named " + name + "."); return true; }
                if (!r.id().toString().equals(pendingRelease.get(p.getUniqueId()))) {
                    String err = manager.releaseCheck(p, r);
                    if (err != null) { sender.sendMessage("§c" + err); return true; }
                    pendingRelease.put(p.getUniqueId(), r.id().toString());
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    sender.sendMessage("§eRelease " + r.name() + " to the town?");
                    sender.sendMessage("§e" + r.name() + " becomes a citizen of " + (f == null ? "your faction" : f.name())
                            + " — counts toward its population, is paid on the faction's rails, and keeps name, role, level and purse.");
                    sender.sendMessage("§cThe release is PERMANENT — there is no way back to your household. Run /npc release " + name + " again to confirm.");
                    return true;
                }
                pendingRelease.remove(p.getUniqueId());
                String err = manager.releaseToTown(p, r);
                sender.sendMessage(err == null ? "§a" + r.name() + " is now a citizen of the town." : "§c" + err);
            }
            case "baker" -> {
                // §40: a baker's auto-find wheat toggle — query with no third arg, set with on|off.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc baker <name> [on|off] — the baker's auto-find wheat toggle (§40)."); return true; }
                String name = args.length >= 3
                        ? String.join(" ", Arrays.copyOfRange(args, 1, args.length - 1))
                        : String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                NpcRecord r = manager.findBakerFor(p, name);
                if (r == null) { sender.sendMessage("No baker named " + name + " in your household or faction."); return true; }
                String err = manager.bakerDirectCheck(p, r);
                if (err != null) { sender.sendMessage("§c" + err); return true; }
                if (args.length >= 3) {
                    String v = args[args.length - 1].toLowerCase();
                    if (!v.equals("on") && !v.equals("off")) { sender.sendMessage("Usage: /npc baker <name> [on|off]"); return true; }
                    r.setBakerAutoFind(v.equals("on"));
                    manager.save();
                }
                sender.sendMessage("§e" + r.name() + " the baker — auto-find wheat: " + (r.bakerAutoFind() ? "§aON" : "§cOFF"));
                sender.sendMessage(r.bakerAutoFind()
                        ? "§7Searches the town's storage for wheat: assigned chest, material, food, town stores."
                        : "§7Takes wheat ONLY from his assigned chest (material chest while he has none).");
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
            case "factions" -> {
                // NPC-faction overview (console-safe: the RCON/admin status surface).
                if (args.length >= 2 && args[1].equalsIgnoreCase("seed")) {
                    if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("Admin only."); return true; }
                    manager.seedNpcFactionsIfNeeded();
                    sender.sendMessage("NPC faction seeding checked (seeds once; see /npc factions).");
                }
                manager.npcFactionOverviewLines().forEach(sender::sendMessage);
            }
            case "project" -> project(sender, args);
            case "building" -> {
                // §28.10d ARENA seam (Phase 10): register a sibling building type (admin).
                if (args.length >= 3 && args[1].equalsIgnoreCase("register")) {
                    if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("Admin only."); return true; }
                    sender.sendMessage(manager.registerBuildingType(args[2], sender.getName())
                            ? "Building type " + args[2].toUpperCase() + " registered." : "Bad type name.");
                } else sender.sendMessage("Registered building types: " + manager.registeredBuildingTypes());
            }
            case "director" -> director(sender, args);
            case "spy" -> spy(sender, args);
            case "merc" -> {
                // The /npc hub's door onto the §29 board (the board itself lives on /merc + /f mercenary).
                if (args.length >= 2 && args[1].equalsIgnoreCase("status")) manager.mercenary().statusLines().forEach(sender::sendMessage);
                else if (sender instanceof Player p) manager.mercenary().openBoard(p);
                else manager.mercenary().statusLines().forEach(sender::sendMessage);
            }
            case "standing" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                manager.standingLines(p).forEach(sender::sendMessage);
            }
            case "vote" -> vote(sender, args);
            case "politics" -> politics(sender, args);
            case "ideology" -> ideology(sender, args);
            case "toggle" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                String err = manager.toggleNpcs(p);
                sender.sendMessage(err == null ? "Toggled." : err);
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
            case "requests" -> {
                if (args.length >= 3 && args[1].equalsIgnoreCase("pilgrimage")) {
                    if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                    NpcRecord target = null;
                    for (NpcRecord r : manager.records()) if (r.name().equalsIgnoreCase(args[2])) { target = r; break; }
                    if (target == null) { sender.sendMessage("No citizen named " + args[2] + "."); return true; }
                    String err = manager.filePilgrimageRequest(target, args.length >= 4 ? String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)) : "");
                    sender.sendMessage(err == null ? "Pilgrimage request filed for " + target.name() + " — it rides the /npc requests board (§F13.11); officers grant or deny it there." : err);
                }
                else if (sender instanceof Player p) hub.openRequests(p); else sender.sendMessage("Players only.");
            }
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

    /** /npc spy ... — FULL text parity with the hub Espionage page (§25.11). Leader/officer-gated; reports are handler secrets. */
    private void spy(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("status")) {
            manager.spyStatusLines().forEach(sender::sendMessage);
            return;
        }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (status is console-safe: /npc spy status)."); return; }
        if (args.length < 2) { manager.espionageLines(p).forEach(sender::sendMessage); return; }
        switch (args[1].toLowerCase()) {
            case "plant" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc spy plant <citizen name> <target faction> — the citizen moves into the target and lives there under cover."); return; }
                String err = manager.plantAgent(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                sender.sendMessage(err == null ? "Planted. " + args[2] + " now lives in the target under cover (mission: OBSERVE). Reports file on the daily cycle." : err);
            }
            case "recall" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc spy recall <citizen name>"); return; }
                String err = manager.recallAgent(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                sender.sendMessage(err == null ? "Recalled home — cover ended cleanly." : err);
            }
            case "mission" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc spy mission <citizen name> observe|steal-funds|steal-documents|sabotage|boost — there is NO assassination mission."); return; }
                String err = manager.setAgentMission(p, args[2], args[3]);
                sender.sendMessage(err == null ? "Mission set: " + args[3].toUpperCase() + " (resolves on the daily cycle; every mission rolls exposure)." : err);
            }
            case "reports" -> manager.reportLines(p).forEach(sender::sendMessage);
            case "report" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc spy report <target faction> — pull a full report set now (cooldown applies)."); return; }
                String err = manager.demandReport(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                sender.sendMessage(err == null ? "Report compiled — see /npc spy reports." : err);
            }
            case "sweep" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc spy sweep <treasury/day> (0 stops) — fund counter-intelligence sweeps in YOUR faction."); return; }
                try {
                    String err = manager.fundSweep(p, Double.parseDouble(args[2]));
                    sender.sendMessage(err == null ? "Sweep funding set — sweeps resolve on the daily cycle against foreign agents resident here." : err);
                } catch (NumberFormatException e) { sender.sendMessage("Amount must be a number."); }
            }
            default -> manager.espionageLines(p).forEach(sender::sendMessage);
        }
    }

    /** /npc director ... — FULL text parity with the Director panel in the hub. Leader-only mutations. */

    /** §30 surfaces (text parity for the hub Projects panel + the /f Projects page shape). */
    private void project(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("status")) {
            // Console/RCON surface (§30.13).
            sender.sendMessage("Great Projects: " + manager.projects().projects.size() + " recorded, "
                    + manager.projects().annals.size() + " Annals entries, "
                    + manager.projects().mintLedger.size() + " ledgered Great Work mints.");
            for (var r : manager.projects().projects.values())
                sender.sendMessage(r.type + " [" + r.state + "] stage " + r.stage + " — " + r.hostName
                        + " · builder credit: " + r.originalBuilderName + " · id " + r.id.substring(0, 8));
            return;
        }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (console: /npc project status)."); return; }
        if (args.length < 2) { hub.openProjects(p); return; }
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        switch (args[1].toLowerCase()) {
            case "list" -> { if (f == null) { sender.sendMessage("Faction only."); return; } manager.projectLines(f.id()).forEach(sender::sendMessage); }
            case "propose" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc project propose <type> [partners a,b] [dedication...]"); return; }
                String partners = "", dedication = "";
                if (args.length >= 4 && args[3].contains(",")) partners = args[3];
                int di = partners.isBlank() ? 3 : 4;
                if (args.length > di) dedication = String.join(" ", java.util.Arrays.copyOfRange(args, di, args.length));
                String err = manager.proposeProject(p, args[2], partners, dedication);
                sender.sendMessage(err == null ? "Draft proposed. A leader approves it: /npc project approve <id> (joint projects need EVERY partner leader, R22)." : err);
            }
            case "approve" -> {
                var rec = findProject(args.length >= 3 ? args[2] : "");
                if (rec == null) { sender.sendMessage("No project with that id prefix."); return; }
                String err = manager.approveProject(p, rec.id);
                sender.sendMessage(err == null ? "Approved — the project is ACTIVE." : err);
            }
            case "pause", "resume", "abandon", "demolish" -> {
                var rec = findProject(args.length >= 3 ? args[2] : "");
                if (rec == null) { sender.sendMessage("No project with that id prefix."); return; }
                String err = manager.projectControl(p, rec.id, args[1]);
                sender.sendMessage(err == null ? "Done: " + args[1] + "." : err);
            }
            case "rededicate" -> {
                var rec = findProject(args.length >= 3 ? args[2] : "");
                if (rec == null || args.length < 4) { sender.sendMessage("Usage: /npc project rededicate <id> <new name...> (append-only, R25)"); return; }
                String err = manager.rededicateProject(p, rec.id, String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                sender.sendMessage(err == null ? "Rededicated — the old name stays in the Annals (append-only)." : err);
            }
            case "supplier", "contractor" -> {
                var rec = findProject(args.length >= 3 ? args[2] : "");
                if (rec == null || args.length < 4) { sender.sendMessage("Usage: /npc project " + args[1] + " <id> <company name> (R21)"); return; }
                String err = manager.setProjectCompany(p, rec.id, args[1], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                sender.sendMessage(err == null ? "Set: " + args[1] + "." : err);
            }
            case "allocate" -> { if (f == null) { sender.sendMessage("Faction only."); return; } manager.projectLines(f.id()).forEach(sender::sendMessage); }
            default -> sender.sendMessage("Usage: /npc project <list|propose|approve|pause|resume|abandon|demolish|rededicate|supplier|contractor|allocate|status>");
        }
    }

    private com.argutus.npcs.store.ProjectStore.ProjectRec findProject(String prefix) {
        if (prefix == null || prefix.isBlank()) return null;
        for (var r : manager.projects().projects.values()) if (r.id.startsWith(prefix)) return r;
        return null;
    }

    private void director(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("status")) {
            manager.directorStatusLines().forEach(sender::sendMessage);
            return;
        }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (status is console-safe: /npc director status)."); return; }
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) { sender.sendMessage("Directors serve factions — join one first."); return; }
        boolean leader = f.leader() != null && f.leader().equals(p.getUniqueId());
        var entry = manager.phase9().directorFor(f.id().toString());
        if (args.length < 2) {
            manager.directorPanelLines(f).forEach(sender::sendMessage);
            return;
        }
        switch (args[1].toLowerCase()) {
            case "mandate" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the mandate."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director mandate off|advisor|steward|viceroy"); return; }
                try {
                    var m = com.argutus.npcs.logic.FactionDirectorMath.Mandate.valueOf(args[2].toUpperCase());
                    var cap = com.argutus.npcs.logic.FactionDirectorMath.mandateCap(f.governmentId());
                    if (m.ordinal() > cap.ordinal()) { sender.sendMessage("Anarchist directors cap at " + cap + " (a coordinator, not a state)."); return; }
                    entry.mandate = m;
                    manager.save();
                    sender.sendMessage("Director mandate set to " + m + ". Revocable instantly, here or in the panel.");
                } catch (IllegalArgumentException e) { sender.sendMessage("Unknown mandate: " + args[2]); }
            }
            case "posture" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the growth posture."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director posture maintain|grow|consolidate"); return; }
                try {
                    entry.posture = com.argutus.npcs.logic.GrowthLoopMath.Posture.valueOf(args[2].toUpperCase());
                    manager.save();
                    sender.sendMessage("Growth posture: " + entry.posture + " (claims are NEVER auto-bought — GROW queues them for your approval).");
                } catch (IllegalArgumentException e) { sender.sendMessage("Unknown posture: " + args[2]); }
            }
            case "target" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the population target."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director target <citizens>"); return; }
                try { entry.populationTarget = Math.max(0, Integer.parseInt(args[2])); manager.save(); sender.sendMessage("Population target: " + entry.populationTarget); }
                catch (NumberFormatException e) { sender.sendMessage("Not a number: " + args[2]); }
            }
            case "budget" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets budget caps."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director budget <daily cap> [per-action cap] — the Director NEVER overspends these."); return; }
                try {
                    entry.dailyBudgetCap = Math.max(0, Double.parseDouble(args[2]));
                    if (args.length >= 4) entry.actionCap = Math.max(0, Double.parseDouble(args[3]));
                    manager.save();
                    sender.sendMessage("Director budgets: daily " + (long) entry.dailyBudgetCap + ", per-action " + (long) entry.actionCap + ".");
                } catch (NumberFormatException e) { sender.sendMessage("Not a number."); }
            }
            case "briefing" -> { if (entry.briefing.isEmpty()) sender.sendMessage("No briefing yet — the first lands at the daily cycle."); else entry.briefing.forEach(sender::sendMessage); }
            case "log" -> { if (entry.activityLog.isEmpty()) sender.sendMessage("The Director has done nothing yet."); else entry.activityLog.forEach(l -> sender.sendMessage("· " + l)); }
            case "approveclaim" -> {
                if (!leader) { sender.sendMessage("Claims are the leader's signature — only the leader approves."); return; }
                String err = manager.approveQueuedClaim(p);
                sender.sendMessage(err == null ? "Claim approved and bought from the treasury." : err);
            }
            case "undo" -> {
                if (!leader) { sender.sendMessage("Only the faction leader can undo Director actions."); return; }
                String err = manager.undoDirectorAction(p);
                sender.sendMessage(err == null ? "Undone (escrow refunded / queue entry removed / project cancelled)." : err);
            }
            case "statecompany" -> {
                if (!leader) { sender.sendMessage("Only the faction leader approves state companies."); return; }
                if (manager.phase9().isNpcFaction(f.id().toString())) { sender.sendMessage("NPC factions found state companies on their own Director cycle."); return; }
                // Advisor-proposal one-click approval path (SS25.8): leader approval substitutes for VICEROY.
                String form = com.argutus.npcs.logic.GrowthLoopMath.stateCompanyForm(f.governmentId());
                if (form == null) { sender.sendMessage("Your government founds no state companies (Republic/Oligarchy manage charters instead; Anarchist has no state)."); return; }
                java.util.List<String> wl = args.length >= 3 ? java.util.List.of(args[2].toLowerCase()) : entry.industryWhitelist;
                String done = manager.foundStateCompany(f, entry.stateCompanyMax, entry.stateCompanyBudgetCap, wl, null);
                if (done == null) sender.sendMessage("Could not found a state company (caps, budget, CEO availability, or Companies offline).");
                else {
                    com.argutus.npcs.store.NpcFactionStore.logActivity(entry, manager.town().dayIndex, "FOUND_COMPANY", 0, "Leader-approved: " + done, "-", "-");
                    manager.save();
                    sender.sendMessage("Founded: " + done);
                }
            }
            case "autoplot" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the auto-plot opt-in."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director autoplot on|off — VICEROY only; picks plots inside ALREADY-OWNED claims, never claims land (§25.7 amendment). Now: " + (entry.autoPlot ? "ON" : "OFF")); return; }
                entry.autoPlot = args[2].equalsIgnoreCase("on");
                manager.save();
                sender.sendMessage("Director auto-plot " + (entry.autoPlot ? "ON" : "OFF") + " (takes effect at VICEROY; turning it off stops future auto-plots, in-progress builds finish).");
            }
            case "autoplan" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the auto-plan opt-in."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director autoplan on|off — VICEROY only; auto-approves STOCK government templates only, custom blueprints still need your approval (§25.7 amendment). Now: " + (entry.autoPlan ? "ON" : "OFF")); return; }
                entry.autoPlan = args[2].equalsIgnoreCase("on");
                manager.save();
                sender.sendMessage("Director auto-plan " + (entry.autoPlan ? "ON" : "OFF") + " (takes effect at VICEROY; turning it off stops future auto-approvals, in-progress builds finish).");
            }
            case "autochest" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the auto-chest opt-in."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director autochest on|off — VICEROY only; designates an EXISTING chest inside ALREADY-OWNED claims as a missing food/material store, never places one and never overrides a designation (§25.7 amendment extension). Now: " + (entry.autoChest ? "ON" : "OFF")); return; }
                entry.autoChest = args[2].equalsIgnoreCase("on");
                manager.save();
                sender.sendMessage("Director auto-chest " + (entry.autoChest ? "ON" : "OFF") + " (takes effect at VICEROY; turning it off stops future auto-designations, designations already made stay until changed or undone).");
            }
            case "terraform" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the terraform switch."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director terraform on|off — site prep at project starts: builders fell trees and level terrain SLIGHTLY (config cap) inside ALREADY-OWNED claims only; player builds are protected by the Core placed-block registry + seed-diff + tree rule (§35). Default ON. Now: " + (entry.terraform ? "ON" : "OFF")); return; }
                entry.terraform = args[2].equalsIgnoreCase("on");
                manager.save();
                sender.sendMessage("Director terraform " + (entry.terraform ? "ON" : "OFF") + " (applies at the next project start; turning it off stops future site prep, projects already started finish as planned).");
            }
            case "awaywork" -> {
                if (!leader) { sender.sendMessage("Only the faction leader sets the away-work switch."); return; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc director awaywork on|off — self-running NPCs (§37): at the daily cycle, NPCs nobody watched work today are SIMULATED (production roles yield into their output chest; builders advance faction projects under a daily block budget). Live work always wins — nobody works twice. Default ON. Now: " + (entry.awayWork ? "ON" : "OFF")); return; }
                entry.awayWork = args[2].equalsIgnoreCase("on");
                manager.save();
                sender.sendMessage("Director away-work " + (entry.awayWork ? "ON" : "OFF") + " (applies at the next daily cycle; turning it off stops future simulation, live work is unaffected).");
            }
            case "ai" -> {
                // §44 (1.5.9): the per-TOWN Faction AI switch — Tyler's ruling is city-by-city,
                // so the switch names a TOWN: /npc director ai <town> on|off.
                if (args.length < 3) {
                    var myTowns = manager.towns().townsOf(f.id());
                    if (myTowns.isEmpty()) { sender.sendMessage("Your faction has no towns yet — the AI switch lives on a town (§44)."); return; }
                    sender.sendMessage("Faction AI by town (§44 — OFF silences the Director for that town only; mandates are preserved):");
                    for (var t : myTowns) sender.sendMessage("· " + t.name + (t.capital ? " (capital)" : "") + ": " + (t.aiEnabled ? "ON" : "OFF"));
                    sender.sendMessage("Flip one: /npc director ai <town> on|off (leader; admins may name another faction's town).");
                    return;
                }
                String last = args[args.length - 1];
                if (args.length < 4 || !(last.equalsIgnoreCase("on") || last.equalsIgnoreCase("off"))) {
                    sender.sendMessage("Usage: /npc director ai <town> on|off — the per-town Faction AI switch (§44): OFF = the Director makes no decisions for that town (job assignments for its citizens, its project starts, founding from it; for the capital also growth hires, claim buying/queueing, state + NPC companies). Citizens' wages, food and lives are not Director decisions and continue, and neither is the §37 away-work simulation (its own switch). Default ON.");
                    return;
                }
                boolean on = last.equalsIgnoreCase("on");
                String townName = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length - 1));
                var town = manager.towns().townByName(f.id(), townName);
                if (town != null) {
                    if (!leader) { sender.sendMessage("Only the faction leader flips a town's AI switch."); return; }
                    String err = manager.towns().setTownAi(town, on, p.getName());
                    sender.sendMessage(err == null ? "Faction AI " + (on ? "ON" : "OFF") + " for " + town.name + "." : err);
                    return;
                }
                // Not one of the sender's towns: the admin path (NPC factions' towns included).
                if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("No town named " + townName + " in your faction."); return; }
                com.argutus.npcs.model.Town found = null;
                String foundIn = null;
                for (var other : manager.factions().allFactions()) {
                    var t2 = manager.towns().townByName(other.id(), townName);
                    if (t2 != null) { found = t2; foundIn = other.name(); break; }
                }
                if (found == null) { sender.sendMessage("No town named " + townName + " anywhere."); return; }
                String err = manager.towns().setTownAi(found, on, sender.getName());
                sender.sendMessage(err == null ? "Faction AI " + (on ? "ON" : "OFF") + " for " + found.name + " (" + foundIn + ")." : err);
            }
            case "plan" -> {
                if (!leader) { sender.sendMessage("Only the faction leader approves the building plan."); return; }
                if (args.length >= 4 && args[2].equalsIgnoreCase("add")) {
                    entry.approvedPlan.add(args[3].toUpperCase());
                    manager.save();
                    sender.sendMessage("Added " + args[3].toUpperCase() + " to the leader-approved plan (VICEROY queues from this list).");
                } else if (args.length >= 3 && args[2].equalsIgnoreCase("clear")) {
                    entry.approvedPlan.clear();
                    manager.save();
                    sender.sendMessage("Approved plan cleared.");
                } else sender.sendMessage("Approved plan: " + entry.approvedPlan + " — /npc director plan add <TEMPLATE> | clear");
            }
            default -> sender.sendMessage("Usage: /npc director [mandate|posture|target|budget|briefing|log|approveclaim|undo|statecompany|plan|autoplot|autoplan|autochest|terraform|awaywork|ai|status]");
        }
    }

    /** /npc vote — ballot surface (parity with the hub Ballots page). The Director never touches a ballot; only cast writes one. */
    private void vote(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return; }
        if (args.length >= 4 && args[1].equalsIgnoreCase("cast")) {
            String err = manager.castBallot(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
            sender.sendMessage(err == null ? "Ballot cast. It counts exactly once — no weight, no privilege (§25.10). Change it any time before the window closes." : err);
            return;
        }
        manager.ballotLines(p).forEach(sender::sendMessage);
    }

    /** /npc politics — politics page as text + the §25.3/§25.9 player actions. */
    private void politics(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("status")) {
            // Console-safe overview of every NPC faction's politics (RCON surface).
            for (var e : manager.phase9().npcFactions.values()) {
                if (e.factionId.startsWith("shadow:")) continue;
                sender.sendMessage(e.name + " (" + e.governmentId + ") · control " + e.control + " · leader " + e.leaderName
                        + " · persona " + e.persona + " · alliances " + e.alliances.size()
                        + " · civil war " + (e.civilWarWith.isBlank() ? "no" : "YES") + " · members " + manager.phase9().membersOf(e.factionId).size());
            }
            sender.sendMessage("Open ballots: " + manager.phase9().ballots.stream().filter(b -> b.open).count());
            return;
        }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (status is console-safe: /npc politics status)."); return; }
        if (args.length < 2) { manager.politicsLines(p).forEach(sender::sendMessage); return; }
        switch (args[1].toLowerCase()) {
            case "abdicate" -> {
                String err = manager.abdicate(p);
                sender.sendMessage(err == null ? "Abdicated. The Director resumes control; your land is untouched — NPC caps bind only NEW claims." : err);
            }
            case "propose" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc politics propose war|alliance <detail> — officers PROPOSE; the Director/daily diplomacy decides."); return; }
                String err = manager.officerPropose(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                sender.sendMessage(err == null ? "Proposal recorded — it feeds the Director's daily diplomacy. Officers cannot declare." : err);
            }
            case "decide" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc politics decide <request-id> approve|deny — officer power over citizen/transit requests (§25.3)."); return; }
                String err = manager.officerDecideRequest(p, args[2], args[3].equalsIgnoreCase("approve"));
                sender.sendMessage(err == null ? "Decided." : err);
            }
            case "support" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc politics support <npc faction name> <amount> — fund its opposition (deniable; attribution = grievance)."); return; }
                try {
                    String err = manager.supportOpposition(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length - 1)), Double.parseDouble(args[args.length - 1]));
                    sender.sendMessage(err == null ? "Done — see the faction log; if the money trail surfaces, a grievance stands." : err);
                } catch (NumberFormatException e) { sender.sendMessage("Amount must be a number (last argument)."); }
            }
            case "recognize", "mediate" -> {
                String err = manager.civilWarStance(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)), args[1]);
                sender.sendMessage(err == null ? "Stance recorded." : err);
            }
            case "record" -> {
                // Admin: record an admin-verified contribution source (contracts/materials/caravans/defense have
                // no per-player sibling record — this is the honest feed, see SPEC §28.17).
                if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("Admin only."); return; }
                if (args.length < 5) { sender.sendMessage("Usage: /npc politics record <player> <contracts|materials|caravans|defense> <count>"); return; }
                var target = manager.plugin().getServer().getOfflinePlayer(args[2]);
                var tf = manager.factions().available() ? manager.factions().factionOf(target.getUniqueId()) : null;
                if (tf == null || !manager.phase9().isNpcFaction(tf.id().toString())) { sender.sendMessage("That player is not in an NPC faction."); return; }
                var me = manager.phase9().member(tf.id().toString(), target.getUniqueId().toString());
                try {
                    int n = Integer.parseInt(args[4]);
                    switch (args[3].toLowerCase()) {
                        case "contracts" -> me.contractsCompleted += n;
                        case "materials" -> me.materialsSupplied += n;
                        case "caravans" -> me.caravanRuns += n;
                        case "defense" -> me.defenseActions += n;
                        default -> { sender.sendMessage("Sources: contracts|materials|caravans|defense"); return; }
                    }
                    manager.save();
                    sender.sendMessage("Recorded. " + args[2] + "'s contribution is now " + manager.contributionOf(me) + " (full math in their /npc standing).");
                } catch (NumberFormatException e) { sender.sendMessage("Count must be a number."); }
            }
            default -> manager.politicsLines(p).forEach(sender::sendMessage);
        }
    }

    /** /npc ideology — ideology page as text + campaign/defense actions (parity with the hub Ideology page). */
    private void ideology(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return; }
        if (args.length < 2) { manager.ideologyLines(p, null).forEach(sender::sendMessage); return; }
        switch (args[1].toLowerCase()) {
            case "view" -> manager.ideologyLines(p, args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : null).forEach(sender::sendMessage);
            case "campaign" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc ideology campaign <target faction> [ideology] — needs a channel (border/trade/tunnel/subway/espionage); cost scales with target population + distance."); return; }
                // Last arg is the ideology only if it names a government; otherwise the whole tail is the faction name.
                String[] govs = {"republic", "collective", "technocracy", "feudal", "theocracy", "junta", "fascist", "monarchy", "warband", "anarchist", "oligarchy"};
                String last = args[args.length - 1].toLowerCase();
                boolean lastIsGov = java.util.Arrays.asList(govs).contains(last);
                String target = String.join(" ", java.util.Arrays.copyOfRange(args, 2, lastIsGov ? args.length - 1 : args.length));
                String err = manager.startCampaign(p, target, lastIsGov ? last : "");
                sender.sendMessage(err == null ? "Campaign running — treasury pays daily; stop it with /npc ideology stop <faction>." : err);
            }
            case "stop" -> {
                if (args.length < 3) { sender.sendMessage("Usage: /npc ideology stop <target faction>"); return; }
                String err = manager.stopCampaign(p, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                sender.sendMessage(err == null ? "Campaign stopped." : err);
            }
            case "defense" -> {
                if (args.length < 4) { sender.sendMessage("Usage: /npc ideology defense counter <amount/day> | borders <true/false> | censorship <true/false> | purge <ideology>"); return; }
                String err = manager.setDefense(p, args[2], args[3]);
                sender.sendMessage(err == null ? "Defense set." : err);
            }
            default -> manager.ideologyLines(p, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))).forEach(sender::sendMessage);
        }
    }

    private void help(CommandSender s) {
        s.sendMessage("ArgutusNpcs — citizens & workers addon for ArgutusFactions");
        s.sendMessage("/npc — open the GUI hub (hire, payroll, standing, town, stores)");
        s.sendMessage("/npc hire <role> — hire directly (farmer, baker, woodcutter, fisher, miner, digger, guard, hauler, builder, resident, banker, broker, shopkeeper)");
        s.sendMessage("/npc baker <name> [on|off] — a baker's auto-find wheat toggle (§40; ON searches the town's storage, OFF = his assigned chest only)");
        s.sendMessage("/npc release <name> — release YOUR worker to YOUR faction as a citizen (§38; two-step confirm; PERMANENT, one-way)");
        s.sendMessage("/npc list — your NPCs at a glance");
        s.sendMessage("/npc transport|prisoners|family|requests|health — the v1.1 panels (also in the hub)");
        s.sendMessage("/npc project <list|propose|approve|pause|resume|abandon|demolish|rededicate|supplier|contractor|allocate|status> — Great Projects (§30)");
        s.sendMessage("/npc requests pilgrimage <citizen> [site] — file a citizen pilgrimage request (§F13.11)");
        s.sendMessage("/npc season — current season state");
        s.sendMessage("/npc marry <citizen> — marry any adult NPC (they keep their job + become Ambassador); /npc heir <child> — designate your heir");
        s.sendMessage("/npc ambassador appoint <citizen> <faction> | expel <citizen> — the diplomatic service; /npc transfers — foreign-spouse approvals");
        s.sendMessage("/npc propose <player> · /npc accept · /npc divorce — player-player marriage; /npc dynasty — your house's line");
        s.sendMessage("/npc foster <child> <faction> · /npc foster approve <child> — fosterage; /npc heraldry [shield] — your line's arms");
        s.sendMessage("/npc road a|b — mark a road between two points (faction)");
        s.sendMessage("/npc info — counts; /npc daily — admin: run the 04:00 processing now");
        s.sendMessage("/npc director — the Faction Director panel as text: mandate|posture|target|budget|briefing|log|approveclaim|undo|statecompany|plan|autoplot|autoplan|autochest|terraform|awaywork|ai <town> on|off|status");
        s.sendMessage("/npc factions — NPC-faction overview (seeded factions, stage, population); /npc factions seed — admin seeding check");
        s.sendMessage("/npc standing — YOUR full contribution math in your NPC faction (points, tenure, next rank — nothing hidden)");
        s.sendMessage("/npc vote [cast <ballot-id> <option>] — open ballots in your NPC faction (§25.10; one ballot, changeable, abstention is the default)");
        s.sendMessage("/npc politics — your faction's politics page; propose war|alliance <detail> (officers), decide <request-id> approve|deny (officers), abdicate (graduated leader), support <faction> <amount>, recognize|mediate <faction>, status (console-safe)");
        s.sendMessage("/npc ideology [view <faction>] — sympathy, movements, defenses; campaign <faction> [ideology], stop <faction>, defense counter|borders|censorship|purge ...");
        s.sendMessage("/npc spy — your espionage network (§25.11, leader/officer): plant <citizen> <faction> · recall <citizen> · mission <citizen> observe|steal-funds|steal-documents|sabotage|boost · reports · report <faction> · sweep <amount/day> · status (console-safe). NO assassination mission exists.");
        s.sendMessage("/npc merc — the mercenary board (§29; full surface on /merc: board|hire|join|found|band|status). UNPAID = THEY LEAVE.");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "hire", "list", "release", "baker", "road", "info", "daily", "gazette",
                "transport", "prisoners", "family", "requests", "health", "season", "director", "factions", "toggle",
                "standing", "vote", "politics", "ideology", "spy", "merc",
                "marry", "heir", "ambassador", "transfers", "propose", "accept", "divorce", "dynasty", "foster", "heraldry", "project", "building");
        if (args.length == 2 && args[0].equalsIgnoreCase("spy")) return List.of("plant", "recall", "mission", "reports", "report", "sweep", "status");
        if (args.length == 4 && args[0].equalsIgnoreCase("spy") && args[1].equalsIgnoreCase("mission")) return List.of("observe", "steal-funds", "steal-documents", "sabotage", "boost");
        if (args.length == 2 && args[0].equalsIgnoreCase("vote")) return List.of("cast");
        if (args.length == 2 && args[0].equalsIgnoreCase("politics")) return List.of("propose", "decide", "abdicate", "support", "recognize", "mediate", "record", "status");
        if (args.length == 3 && args[0].equalsIgnoreCase("politics") && args[1].equalsIgnoreCase("propose")) return List.of("war", "alliance");
        if (args.length == 4 && args[0].equalsIgnoreCase("politics") && args[1].equalsIgnoreCase("record")) return List.of("contracts", "materials", "caravans", "defense");
        if (args.length == 2 && args[0].equalsIgnoreCase("ideology")) return List.of("view", "campaign", "stop", "defense");
        if (args.length == 3 && args[0].equalsIgnoreCase("ideology") && args[1].equalsIgnoreCase("defense")) return List.of("counter", "borders", "censorship", "purge");
        if (args.length == 2 && args[0].equalsIgnoreCase("director")) return List.of("mandate", "posture", "target", "budget", "briefing", "log", "approveclaim", "undo", "statecompany", "plan", "autoplot", "autoplan", "autochest", "terraform", "awaywork", "ai", "status");
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("ai") && sender instanceof Player tp) {
            var tf = manager.factions().available() ? manager.factions().factionOf(tp.getUniqueId()) : null;
            if (tf == null) return List.of();
            List<String> names = new ArrayList<>();
            for (var t : manager.towns().townsOf(tf.id())) names.add(t.name);
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && (args[1].equalsIgnoreCase("autoplot") || args[1].equalsIgnoreCase("autoplan") || args[1].equalsIgnoreCase("autochest") || args[1].equalsIgnoreCase("terraform") || args[1].equalsIgnoreCase("awaywork"))) return List.of("on", "off");
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("mandate")) return List.of("off", "advisor", "steward", "viceroy");
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("posture")) return List.of("maintain", "grow", "consolidate");
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("plan")) return List.of("add", "clear");
        if (args.length == 2 && args[0].equalsIgnoreCase("factions")) return List.of("seed");
        if (args.length == 2 && args[0].equalsIgnoreCase("hire")) {
            List<String> out = new ArrayList<>();
            for (NpcRole r : NpcRole.values()) out.add(r.name().toLowerCase());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("baker") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            var bf = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            for (NpcRecord r : manager.records()) {
                if (r.role() != com.argutus.npcs.model.NpcRole.BAKER) continue;
                boolean own = r.ownerType() == com.argutus.npcs.model.OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString());
                boolean faction = bf != null && r.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && r.ownerId().equals(bf.id().toString());
                if (own || faction) out.add(r.name());
            }
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("baker")) return List.of("on", "off");
        if (args.length == 2 && args[0].equalsIgnoreCase("release") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records()) {
                if (r.ownerType() == com.argutus.npcs.model.OwnerType.PLAYER
                        && r.ownerId().equals(p.getUniqueId().toString()) && r.kind() == NpcKind.WORKER) out.add(r.name());
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("road")) return List.of("a", "b");
        if (args.length == 2 && args[0].equalsIgnoreCase("project")) return List.of("list", "propose", "approve", "pause", "resume", "abandon", "demolish", "rededicate", "supplier", "contractor", "allocate", "status");
        if (args.length == 3 && args[0].equalsIgnoreCase("project") && args[1].equalsIgnoreCase("propose")) return List.of("road", "walls", "cathedral", "harbor", "aqueduct_granary", "hall", "great_work");
        if (args.length == 2 && args[0].equalsIgnoreCase("requests")) return List.of("pilgrimage");
        if (args.length == 2 && args[0].equalsIgnoreCase("building")) return List.of("register");
        return List.of();
    }
}
