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
    private final Map<UUID, String> pendingCompanyHire = new HashMap<>(); // §76 (1.5.38): player -> record id awaiting the confirming company-hire run
    private final Map<UUID, String> pendingCompanyFire = new HashMap<>(); // §76 (1.5.38): player -> record id awaiting the confirming company-fire run
    private final Map<UUID, Location> transportA = new HashMap<>(); // §67: text-transport marks (the GUI keeps its own)
    private final Map<UUID, Location> transportB = new HashMap<>();
    private final Map<UUID, String> pendingExecute = new HashMap<>(); // §67: prisoner execute two-step arm
    private final Map<UUID, String> pendingFire = new HashMap<>(); // §67 addendum 7 (1.5.32): fire/dismiss two-step arm, keyed by record id like its siblings

    /** A prisoner record by name (only records with a prisoners entry resolve). */
    /** §67 addendum 3 (1.5.28, FA-4): the hire usage's role list, built from
     *  NpcRole itself so it can never drift from what the parser accepts. */
    private static String hireRoleList() {
        List<String> citizens = new ArrayList<>(), workers = new ArrayList<>();
        for (NpcRole r : NpcRole.values()) (r.isWorkerRole() ? workers : citizens).add(r.name().toLowerCase());
        return String.join(", ", citizens) + " (citizens) · " + String.join(", ", workers) + " (workers)";
    }

    private NpcRecord prisonerByName(String name) {
        for (NpcRecord r : manager.records()) {
            if (!manager.town().prisoners.containsKey(r.id().toString())) continue;
            if (r.name().equalsIgnoreCase(name)) return r;
        }
        return null;
    }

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
                if (args.length < 2) { sender.sendMessage("Usage: /npc hire <role> — every role hires: " + hireRoleList()); return true; }
                NpcRole role;
                try { role = NpcRole.valueOf(args[1].toUpperCase()); }
                catch (IllegalArgumentException e) { sender.sendMessage("Unknown role: " + args[1]); return true; }
                NpcKind kind = role.isWorkerRole() ? NpcKind.WORKER : NpcKind.CITIZEN;
                String err = manager.hire(p, kind, role);
                sender.sendMessage(err == null ? "Hired! Manage them in /npc." : err);
            }
            case "list" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                // §67 (1.5.25, V-02): the SAME roster the GUI shows — the viewer's
                // own/faction/company records, DEAD/QUIT excluded (visibleTo).
                // §85 (1.5.47): the same owner-band grouping as the GUI roster,
                // and the owner segment names the company/faction where the
                // owning hook can resolve it.
                for (NpcRecord r : com.argutus.npcs.logic.RosterOwnerMath.grouped(hub.visibleTo(p), NpcRecord::ownerType)) {
                    String inj = com.argutus.npcs.HealingManager.injuryLine(r); // §66 (1.5.24): injury state + the mark, same line as the GUI
                    String ownerName = manager.ownerDisplayName(r);
                    sender.sendMessage(r.name() + " — " + r.kind() + " " + r.role() + " · " + r.state()
                            + " · purse " + (long) r.purseBalance() + " · owner " + r.ownerType()
                            + (ownerName == null ? "" : " " + ownerName)
                            // §41 (1.5.6): donor provenance, on gifted citizens only.
                            + (r.giftedByName().isBlank() ? "" : " · gifted by " + r.giftedByName())
                            + (inj.isBlank() ? "" : " · " + inj));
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
            case "company" -> {
                // §76 (1.5.38): the player-company door — hire YOUR household worker or one of YOUR
                // faction's people into YOUR company; fire returns an employee to your faction with
                // their trade intact. CEO only, two-step confirm like §38. Text twin of the hub's Employ button.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length >= 2 && args[1].equalsIgnoreCase("staff")) {
                    // §86 (1.5.47): the Company Staff window as a command — the
                    // hub door's text twin. CEOs only; a non-CEO is refused
                    // cleanly, never shown an empty window.
                    if (manager.playerCompaniesCeoOf(p).isEmpty()) {
                        sender.sendMessage("§cYou are not the CEO of a company — the Company Staff window is for company CEOs (§86).");
                        return true;
                    }
                    hub.openCompanyStaff(p);
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("director")) {
                    // §78 (1.5.38): the player-company Director toggle — CEO only, default OFF.
                    if (args.length < 3 || !(args[2].equalsIgnoreCase("on") || args[2].equalsIgnoreCase("off"))) {
                        sender.sendMessage("Usage: /npc company director on|off — a Director runs YOUR company's NPC workforce on the daily beat (§78): hires from your workers and your faction's resident citizens while the treasury holds the payroll reserve, sheds back to the reserve, posts provisions contracts, delivers board contracts.");
                        return true;
                    }
                    boolean on = args[2].equalsIgnoreCase("on");
                    String err = manager.setPlayerCompanyDirector(p, on);
                    sender.sendMessage(err == null
                            ? (on ? "§aCompany Director ON — it works your company's NPC roster on the daily beat. Your employees, your call: toggle it off any time and they stay as they are."
                                  : "§aCompany Director OFF — from the next beat it takes no actions. Your employees stay as they are.")
                            : "§c" + err);
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("sitebuild")) {
                    // §80 (1.5.40): the CEO orders the company's industry site, or its CORPORATE_OFFICE with "office".
                    boolean office = args.length >= 3 && args[2].equalsIgnoreCase("office");
                    String err = manager.orderCompanyBuild(p, office);
                    sender.sendMessage(err == null
                            ? "§aBuild ordered — the host faction's builders will raise it from your company's material store."
                            : "§c" + err);
                    return true;
                }
                if (args.length < 3 || !(args[1].equalsIgnoreCase("hire") || args[1].equalsIgnoreCase("fire"))) {
                    sender.sendMessage("Usage: /npc company hire <name> | /npc company fire <name> | /npc company director on|off | /npc company sitebuild [office] | /npc company staff — employ an NPC by YOUR company, release one back to your faction, toggle its Director (§76/§78), order its industry site (§80), or open the Company Staff window (§86).");
                    return true;
                }
                boolean hiring = args[1].equalsIgnoreCase("hire");
                String name = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                NpcRecord r = manager.findForCompany(p, name);
                if (r == null) { sender.sendMessage("No NPC named " + name + "."); return true; }
                Map<UUID, String> pending = hiring ? pendingCompanyHire : pendingCompanyFire;
                if (!r.id().toString().equals(pending.get(p.getUniqueId()))) {
                    String err = hiring ? manager.companyHireCheck(p, r) : manager.companyFireCheck(p, r);
                    if (err != null) { sender.sendMessage("§c" + err); return true; }
                    pending.put(p.getUniqueId(), r.id().toString());
                    if (hiring) {
                        var co = manager.playerCompanyCeoOf(p);
                        sender.sendMessage("§eEmploy " + r.name() + " by " + (co == null ? "your company" : co.name()) + "?");
                        sender.sendMessage("§e" + r.name() + " keeps their role — a farmer stays a farmer — and is paid from the company treasury; produce feeds the company's storage.");
                        sender.sendMessage("§cRun /npc company hire " + name + " again to confirm.");
                    } else {
                        sender.sendMessage("§eRelease " + r.name() + " from your company?");
                        sender.sendMessage("§e" + r.name() + " returns to your faction with name, role, level, XP and purse intact — a farmer goes home a farmer.");
                        sender.sendMessage("§cRun /npc company fire " + name + " again to confirm.");
                    }
                    return true;
                }
                pending.remove(p.getUniqueId());
                String err = hiring ? manager.companyHire(p, r) : manager.companyFire(p, r);
                sender.sendMessage(err == null
                        ? (hiring ? "§a" + r.name() + " now works for your company." : "§a" + r.name() + " released — now a citizen of your faction.")
                        : "§c" + err);
            }
            case "cure" -> {
                // §77 (1.5.38): cure an NPC who was turned into a zombie villager before the
                // immunity landed — the zombie body is removed and the person respawns at
                // their anchor, ACTIVE, role/owner/purse intact. Admin, owner, faction
                // leader or company CEO (the manager judges standing).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc cure <name> — restore an NPC who was turned into a zombie villager (§77)."); return true; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                NpcRecord r = manager.findByName(name);
                if (r == null) { sender.sendMessage("No NPC named " + name + "."); return true; }
                String err = manager.cureZombie(p, r);
                sender.sendMessage(err == null
                        ? "§a" + r.name() + " is cured — back on their feet at their anchor, themselves again."
                        : "§c" + err);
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
            case "town" -> {
                // §67 (1.5.25, V-06): the Town & Roads panel as text — same calls the panel makes.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("Towns belong to factions."); return true; }
                if (args.length < 2) {
                    sender.sendMessage("§e" + f.name() + " — " + manager.tierOf(f.id()).name()
                            + " §7· government " + f.governmentId() + " · doctrine " + f.doctrineId());
                    var active = manager.build().activeProject(f.id());
                    sender.sendMessage(active == null ? "§7No active project — projects auto-start when tier + plot + materials allow."
                            : "§7Building: " + active.get("template") + " — " + com.argutus.npcs.build.BuildEngine.progressLineFor(active));
                    // §18.4 naming (1.5.50): the faction's NPC companies, CEOs named — same lines as the Town panel.
                    var npcCos = manager.npcCompanyLines(f.id());
                    if (npcCos.isEmpty()) sender.sendMessage("§7No NPC companies chartered here.");
                    else for (String line : npcCos) sender.sendMessage("§e" + line);
                    var pending = manager.pendingApprovals(f.id());
                    sender.sendMessage(pending.isEmpty() ? "§7No NPC companies await approval."
                            : "§7Awaiting your approval: " + String.join(", ", pending) + " — /npc town approvecompany <industry>");
                    long roads = manager.town().roads.stream().filter(r -> f.id().toString().equals(String.valueOf(r.get("faction-id")))).count();
                    sender.sendMessage("§7Roads: " + roads + " · /npc town memorials · /npc town departures");
                    return true;
                }
                switch (args[1].toLowerCase()) {
                    case "cancelproject" -> {
                        var active = manager.build().activeProject(f.id());
                        if (active == null) { sender.sendMessage("No active project to cancel."); return true; }
                        manager.build().cancelProject(active);
                        manager.save();
                        sender.sendMessage("§eProject cancelled (cancel mode: "
                                + manager.town().storeFor(NpcManager.factionKey(f.id())).getOrDefault("cancelMode", "stay") + ").");
                    }
                    case "approvecompany" -> {
                        if (args.length < 3) { sender.sendMessage("Usage: /npc town approvecompany <industry> — pending: " + manager.pendingApprovals(f.id())); return true; }
                        boolean ok = manager.approveNpcCompany(p, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                        sender.sendMessage(ok ? "§aNPC company founded." : "§cCould not found it (needs a resident citizen CEO candidate and treasury loan).");
                    }
                    case "memorials" -> {
                        var list = new ArrayList<>(manager.town().memorials);
                        Collections.reverse(list);
                        if (list.isEmpty()) { sender.sendMessage("§7No memorials yet."); return true; }
                        // §67 addendum 3 (1.5.28, FA-1): the full roll — the GUI
                        // panel pages the whole list, so the text leg prints it
                        // whole too (the silent 20-cap is gone).
                        for (var m : list)
                            sender.sendMessage("§e" + m.get("name") + " §7— " + m.get("race") + " · " + m.get("role")
                                    + " · purse " + (long) ((Number) m.get("purse")).doubleValue()
                                    + " → funeral " + (long) ((Number) m.get("funeral")).doubleValue()
                                    + ", estate " + (long) ((Number) m.get("estate")).doubleValue()
                                    + " · household: " + String.valueOf(m.get("household")));
                    }
                    case "departures" -> {
                        var list = new ArrayList<>(manager.town().departures);
                        Collections.reverse(list);
                        boolean any = false;
                        for (String d : list) {
                            String[] parts = d.split("\\|");
                            if (parts.length < 5 || !parts[0].equals(f.id().toString())) continue;
                            any = true;
                            sender.sendMessage("§e" + parts[1] + " → " + parts[2] + " §7· " + parts[3] + " · " + parts[4]);
                        }
                        if (!any) sender.sendMessage("§7No departures recorded for your faction.");
                    }
                    default -> sender.sendMessage("Usage: /npc town [cancelproject|approvecompany <industry>|memorials|departures]");
                }
            }
            case "store" -> {
                // §67 (1.5.25, V-07): the Stores panel as text — same owner-key store, same writes the panel makes.
                // §87 (1.5.49, audit B2): chest designations (material/food) write EVERY store the
                // designator feeds — his own PLAYER store (his personal workers eat there: drawFood,
                // the baker and the output chest all read storeFor(ownerKeyOf(record))) AND his
                // FACTION store when he has one (the write the old code made; faction behaviour
                // unchanged). Pre-§87 a faction member's designation landed ONLY in the faction
                // store, so his own workers starved on a faithfully designated chest. plot/prison/
                // cancelMode keep the single-store resolution their readers use (logic/StoreDesignation).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                String playerKey = NpcManager.playerKey(p.getUniqueId());
                String factionKey = f != null ? NpcManager.factionKey(f.id()) : null;
                var store = manager.town().storeFor(com.argutus.npcs.logic.StoreDesignation.singleTarget(playerKey, factionKey));
                if (args.length < 2) {
                    if (f == null) {
                        sender.sendMessage("§eStores — material §f" + store.getOrDefault("material", "—") + " §7· food §f" + store.getOrDefault("food", "—")
                                + " §7· plot §f" + store.getOrDefault("plot", "—") + " §7· prison §f" + store.getOrDefault("prison", "—")
                                + " §7· cancel mode §f" + store.getOrDefault("cancelMode", "stay"));
                    } else {
                        var own = manager.town().storeFor(playerKey);
                        sender.sendMessage("§eYOUR stores — material §f" + own.getOrDefault("material", "—") + " §7· food §f" + own.getOrDefault("food", "—")
                                + " §7(your own workers eat and deliver here)");
                        sender.sendMessage("§eYour FACTION's stores — material §f" + store.getOrDefault("material", "—") + " §7· food §f" + store.getOrDefault("food", "—")
                                + " §7· plot §f" + store.getOrDefault("plot", "—") + " §7· prison §f" + store.getOrDefault("prison", "—")
                                + " §7· cancel mode §f" + store.getOrDefault("cancelMode", "stay"));
                    }
                    sender.sendMessage("§7Set: /npc store material|food (look at a chest) · plot|prison (stand at the point) · cancelmode");
                    return true;
                }
                switch (args[1].toLowerCase()) {
                    case "material", "food" -> {
                        var target = p.getTargetBlockExact(6);
                        if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                            String field = args[1].toLowerCase();
                            String ref = com.argutus.npcs.build.BuildEngine.locRef(target.getLocation());
                            for (String k : com.argutus.npcs.logic.StoreDesignation.chestTargets(playerKey, factionKey))
                                manager.town().storeFor(k).put(field, ref);
                            manager.save();
                            sender.sendMessage("§aDesignated as " + com.argutus.npcs.logic.StoreDesignation.chestName(field, factionKey != null) + ".");
                        } else sender.sendMessage("§cLook at a chest first.");
                    }
                    case "plot" -> {
                        store.put("plot", com.argutus.npcs.build.BuildEngine.locRef(p.getLocation()));
                        manager.save();
                        sender.sendMessage("§aBuild plot marked here (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + "). Projects auto-start when tier + materials allow.");
                        if (f != null) { var cits = manager.citizensOf(f.id()); manager.build().checkAutoStart(f, manager.tierOf(f.id()), manager.industriesOfFaction(f.id()), cits.size(), manager.housedOf(cits)); }
                    }
                    case "prison" -> {
                        store.put("prison", com.argutus.npcs.build.BuildEngine.locRef(p.getLocation()));
                        manager.save();
                        sender.sendMessage("§aPrison point set (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + ") — captives will be held here.");
                    }
                    case "cancelmode" -> {
                        String cur = store.getOrDefault("cancelMode", "stay");
                        store.put("cancelMode", cur.equals("stay") ? "dismantle" : "stay");
                        manager.save();
                        sender.sendMessage("§eCancel mode (" + com.argutus.npcs.logic.StoreDesignation.possessive(factionKey != null) + " stores): " + store.get("cancelMode"));
                    }
                    default -> sender.sendMessage("Usage: /npc store [material|food|plot|prison|cancelmode]");
                }
            }
            case "designate" -> {
                // §67 (1.5.25, V-08): the Designate panel as text.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { hub.openDesignate(p); return true; }
                String err = manager.designateBuilding(p, args[1]);
                sender.sendMessage(err == null ? "§aDesignated! The building is in service — plaque credits you as builder." : "§c" + err);
            }
            case "point" -> {
                // §67 (1.5.25, V-08): the command the Designate panel always cited — now real.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc point <name> — set a functional point (cells/guard/classroom/altar/dock/…) at your feet for the designate checklist."); return true; }
                String pname = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                manager.setPoint(p, pname);
                sender.sendMessage("§aPoint '" + pname.toLowerCase() + "' set at your position — the designate checklist reads it.");
            }
            case "bed", "zone", "chest", "recall", "fire" -> {
                // §67 (1.5.25, V-04): the NPC detail panel's actions as text — same writes the buttons make.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /npc " + args[0].toLowerCase() + " <npc name>"); return true; }
                String name = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
                NpcRecord r = null;
                for (NpcRecord cand : hub.visibleTo(p)) if (cand.name().equalsIgnoreCase(name)) { r = cand; break; }
                if (r == null) { sender.sendMessage("No NPC named " + name + " among yours."); return true; }
                switch (args[0].toLowerCase()) {
                    case "bed" -> { r.setBedRef(com.argutus.npcs.build.BuildEngine.locRef(p.getLocation())); manager.save(); sender.sendMessage("§aBed assigned for " + r.name() + " at your position."); }
                    case "zone" -> { r.setZoneRef(com.argutus.npcs.build.BuildEngine.locRef(p.getLocation())); manager.save(); sender.sendMessage("§aWork zone set for " + r.name() + "."); }
                    case "chest" -> {
                        var target = p.getTargetBlockExact(6);
                        if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                            r.setChestRef(com.argutus.npcs.build.BuildEngine.locRef(target.getLocation()));
                            manager.save();
                            sender.sendMessage("§aOutput chest set for " + r.name() + ".");
                        } else sender.sendMessage("§cLook at a chest first.");
                    }
                    case "recall" -> {
                        r.setAnchorRef(com.argutus.npcs.build.BuildEngine.locRef(p.getLocation()));
                        manager.despawn(r);
                        manager.spawn(r);
                        manager.save();
                        sender.sendMessage("§a" + r.name() + " recalled.");
                    }
                    case "fire" -> {
                        // §67 addendum 7 (1.5.32, audit-fix NEW-A): two-step — the
                        // detail button's ArmGate discipline in text form (the
                        // pendingRelease/pendingExecute idiom): the first run
                        // arms, the second run on the SAME record dismisses.
                        if (!r.id().toString().equals(pendingFire.get(p.getUniqueId()))) {
                            pendingFire.put(p.getUniqueId(), r.id().toString());
                            sender.sendMessage("§eDismiss " + r.name() + "? The dismissal is final — the record is removed and no hire fee comes back. Run /npc fire " + name + " again to confirm.");
                            return true;
                        }
                        pendingFire.remove(p.getUniqueId());
                        manager.fire(p, r);
                        sender.sendMessage("§e" + r.name() + " dismissed.");
                    }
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
                // §67 (1.5.25, V-03): /npc standing is the Standing PANEL's data
                // (infamy/Dread/debt/bounty) — the contribution math moved to
                // /npc politics, where the GUI Politics panel also shows it.
                manager.standingPanelLines(p).forEach(sender::sendMessage);
            }
            case "payroll" -> {
                // §67 (1.5.25, V-05): the Payroll panel as text.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                hub.payrollLines(p).forEach(sender::sendMessage);
            }
            case "influence" -> {
                // §89 (1.5.51): company influence controls + faction influence lines (GUI: /bribe panel).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 2) {
                    String err = manager.influenceToggle(p, args[1], args.length >= 3 ? args[2] : null);
                    sender.sendMessage(err == null ? "Influence settings updated." : err);
                } else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    if (f == null) sender.sendMessage("You are in no faction.");
                    else manager.influenceLines(f).forEach(sender::sendMessage);
                    sender.sendMessage("Controls: /npc influence on|off|target <gov|auto>|coup on|off");
                }
            }
            case "govtool" -> {
                // §89.7 leader government tools.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length < 3) { sender.sendMessage("Usage: /npc govtool <ban-lobbying|unban-lobbying|cap|uncap|subsidize|tithe|audit> <company>"); break; }
                String err = manager.govTool(p, args[1], String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
                sender.sendMessage(err == null ? "Done." : err);
            }
            case "policy" -> {
                // §89.8 Republic corporate-involvement policy ballot (leader proposes, ballot decides).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 2 && args[1].equalsIgnoreCase("propose")) {
                    String err = manager.proposePolicyBallot(p);
                    sender.sendMessage(err == null ? "Policy ballot proposed — members vote in /npc vote." : err);
                } else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    if (f == null) sender.sendMessage("You are in no faction.");
                    else if (!"republic".equalsIgnoreCase(f.governmentId()))
                        sender.sendMessage("Only a Republic chooses its corporate-involvement policy; " + f.name() + " is " + f.governmentId() + ".");
                    else sender.sendMessage("Corporate involvement in " + f.name() + ": "
                            + (Boolean.TRUE.equals(manager.town().republicPolicy.getOrDefault(f.id().toString(), java.util.Map.of()).get("barred"))
                                    ? "BARRED by ballot" : "allowed")
                            + ". Leader: /npc policy propose opens the ballot.");
                }
            }
            case "nonprofit" -> {
                // §89.11/12 non-profits + church charity arms (GUI: /bribe panel).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                if (args.length >= 2 && args[1].equalsIgnoreCase("found")) {
                    if (args.length < 4) { sender.sendMessage("Usage: /npc nonprofit found <mission> <name...>"); break; }
                    String err = manager.foundNonprofit(p, args[2], String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                    sender.sendMessage(err == null ? "Chartered." : err);
                } else if (args.length >= 2 && args[1].equalsIgnoreCase("donate")) {
                    if (args.length < 4) { sender.sendMessage("Usage: /npc nonprofit donate <amount> <name...>"); break; }
                    double amount;
                    try { amount = Double.parseDouble(args[2]); } catch (NumberFormatException e) { sender.sendMessage("Amount must be a number."); break; }
                    String err = manager.donateNonprofit(p, String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)), amount);
                    sender.sendMessage(err == null ? "Donated. Honour follows verified mission output, not parked coin." : err);
                } else {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    var lines = manager.nonprofitLines(f == null ? null : f.id());
                    if (lines.isEmpty()) sender.sendMessage("No non-profits chartered here. Found one: /npc nonprofit found <mission> <name...>");
                    else lines.forEach(sender::sendMessage);
                }
            }
            case "press" -> {
                // §90.1 press (GUI: /bribe panel Press).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    String rest = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "";
                    String err = switch (args[1].toLowerCase()) {
                        case "found" -> args.length >= 4 ? manager.pressFound(p, args[2],
                                String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)))
                                : "Usage: /npc press found <company|church|underground|party> <name...>";
                        case "buy" -> manager.pressBuy(p, rest);
                        case "advertise" -> {
                            if (args.length < 4) yield "Usage: /npc press advertise <amount> <outlet...>";
                            double amt; try { amt = Double.parseDouble(args[2]); }
                            catch (NumberFormatException e) { yield "Amount must be a number."; }
                            yield manager.pressAdvertise(p, amt,
                                    String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)));
                        }
                        case "censor" -> manager.pressCensor(p, rest, true);
                        case "uncensor" -> manager.pressCensor(p, rest, false);
                        default -> "Usage: /npc press [found <kind> <name...>|buy <outlet...>|advertise <amount> <outlet...>|censor|uncensor <outlet...>]";
                    };
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.pressLines(f).forEach(sender::sendMessage);
            }
            case "party" -> {
                // §90.3 political parties (GUI: /bribe panel Parties).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    String err = switch (args[1].toLowerCase()) {
                        case "found" -> args.length >= 4 ? manager.partyFound(p, args[2],
                                String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)))
                                : "Usage: /npc party found <platform-gov> <name...>";
                        case "donate", "company-donate" -> {
                            if (args.length < 4) yield "Usage: /npc party donate|company-donate <amount> <party...>";
                            double amt; try { amt = Double.parseDouble(args[2]); }
                            catch (NumberFormatException e) { yield "Amount must be a number."; }
                            yield manager.partyDonate(p, amt,
                                    String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)),
                                    args[1].equalsIgnoreCase("company-donate"));
                        }
                        case "ban", "absorb", "buy", "campaign" -> args.length >= 3
                                ? manager.partyAct(p, args[1],
                                    String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)))
                                : "Usage: /npc party " + args[1] + " <party...>";
                        default -> "Usage: /npc party [found <gov> <name...>|donate|company-donate <amount> <party...>|ban|absorb|buy|campaign <party...>]";
                    };
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.partyLines(f).forEach(sender::sendMessage);
            }
            case "court" -> {
                // §91.1 courts (GUI: /bribe panel Courts).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    String rest = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "";
                    String err = manager.courtAct(p, args[1], rest);
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.courtLines(f).forEach(sender::sendMessage);
            }
            case "insurance" -> {
                // §91.2 insurance mutuals (GUI: /bribe panel Insurance).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    double amt = 0; String rest = "";
                    if (args[1].equalsIgnoreCase("donate")) {
                        if (args.length < 3) { sender.sendMessage("Usage: /npc insurance donate <amount>"); break; }
                        try { amt = Double.parseDouble(args[2]); } catch (NumberFormatException e) { sender.sendMessage("Amount must be a number."); break; }
                    } else if (args.length >= 3) rest = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    String err = manager.insuranceAct(p, args[1], rest, amt);
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.insuranceLines(f).forEach(sender::sendMessage);
            }
            case "university" -> {
                // §91.3 universities (GUI: /bribe panel Universities).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    double amt = 0; String rest = "";
                    if (args[1].equalsIgnoreCase("donate") || args[1].equalsIgnoreCase("endow")) {
                        if (args.length < 3) { sender.sendMessage("Usage: /npc university donate|endow <amount> [gov]"); break; }
                        try { amt = Double.parseDouble(args[2]); } catch (NumberFormatException e) { sender.sendMessage("Amount must be a number."); break; }
                        if (args.length >= 4) rest = args[3];
                    } else if (args.length >= 3) rest = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                    String err = manager.universityAct(p, args[1], rest, amt);
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.universityLines(f).forEach(sender::sendMessage);
            }
            case "shares" -> {
                // §92.1 shareholders (GUI: /bribe panel Shareholders).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    String err = switch (args[1].toLowerCase()) {
                        case "propose" -> args.length >= 4 ? manager.sharesAct(p, "propose", args[2],
                                String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)))
                                : "Usage: /npc shares propose <ceo-removal|merger|charter|dividend> <company...>";
                        case "vote" -> args.length >= 4 ? manager.sharesAct(p, "vote", args[2], args[3])
                                : "Usage: /npc shares vote <id> yes|no";
                        case "raid" -> args.length >= 3 ? manager.sharesAct(p, "raid",
                                String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)), null)
                                : "Usage: /npc shares raid <company...>";
                        case "pill" -> manager.sharesAct(p, "pill", null, null);
                        default -> "Usage: /npc shares [propose <kind> <company...>|vote <id> yes|no|raid <company...>|pill]";
                    };
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.shareholderLines(f).forEach(sender::sendMessage);
            }
            case "tariff" -> {
                // §92.2 tariffs/embargoes (GUI: /bribe panel Tariffs).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 2) {
                    String rest = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "";
                    String err = manager.tariffAct(p, args[1], rest);
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.tariffLines(f).forEach(sender::sendMessage);
            }
            case "whistle" -> {
                // §92.3 whistleblowers (GUI: /bribe panel Whistleblowers).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); break; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                if (f == null) { sender.sendMessage("You are in no faction."); break; }
                if (args.length >= 3) {
                    String err = manager.whistleAct(p, args[1], args[2]);
                    sender.sendMessage(err == null ? "Done." : err);
                } else manager.whistleLines(f).forEach(sender::sendMessage);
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
            case "transport" -> {
                // §67 (1.5.25, V-09/V-11): the Transport panel as text — marks, builds, infrastructure requests.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { hub.openTransport(p); return true; }
                var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                switch (args[1].toLowerCase()) {
                    case "mark" -> {
                        if (args.length < 3 || !(args[2].equalsIgnoreCase("a") || args[2].equalsIgnoreCase("b"))) { sender.sendMessage("Usage: /npc transport mark a|b"); return true; }
                        if (args[2].equalsIgnoreCase("a")) { transportA.put(p.getUniqueId(), p.getLocation()); sender.sendMessage("§aPoint A marked."); }
                        else { transportB.put(p.getUniqueId(), p.getLocation()); sender.sendMessage("§aPoint B marked."); }
                    }
                    case "build" -> {
                        if (f == null) { sender.sendMessage("Roads and routes belong to factions."); return true; }
                        if (args.length < 3) { sender.sendMessage("Usage: /npc transport build road|bridge|tunnel|subway|sea|port"); return true; }
                        String kind = args[2].toLowerCase();
                        if (kind.equals("port")) {
                            var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                            manager.build().startProject(f, "PORT", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                            sender.sendMessage("§aPORT project queued — builders raise it from the material chest.");
                            return true;
                        }
                        Location a = transportA.get(p.getUniqueId()), b = transportB.get(p.getUniqueId());
                        if (a == null || b == null) { sender.sendMessage("Mark A and B first: /npc transport mark a|b."); return true; }
                        Object proj = null;
                        switch (kind) {
                            case "road" -> proj = manager.build().startRoad(f, a, b);
                            case "bridge" -> proj = manager.build().startBridge(f, a, b, com.argutus.npcs.logic.TransportMath.BridgeTier.WOOD);
                            case "tunnel" -> proj = manager.build().startTunnel(f, a, b, false);
                            case "subway" -> proj = manager.build().startTunnel(f, a, b, true);
                            case "sea" -> {
                                if (manager.build().completedCount(f.id(), "PORT") < 1) { sender.sendMessage("§cBuild a PORT first (/npc transport build port)."); return true; }
                                var route = manager.build().createSeaRoute(f, a, b);
                                sender.sendMessage(route == null ? "§cCould not chart that route." : "§aSea route charted — commission a ship to open it.");
                                return true;
                            }
                            default -> { sender.sendMessage("Usage: /npc transport build road|bridge|tunnel|subway|sea|port"); return true; }
                        }
                        sender.sendMessage(proj == null ? "§cCould not start that project." : "§aProject started — builders will work from the material chest.");
                    }
                    case "request" -> {
                        // §67 (V-11): create an infrastructure request — B must sit on another faction's claim.
                        if (f == null) { sender.sendMessage("Requests belong to factions."); return true; }
                        if (args.length < 3) { sender.sendMessage("Usage: /npc transport request commission|extension|transit (mark B on the other faction's claim)"); return true; }
                        Location a = transportA.get(p.getUniqueId()), b = transportB.get(p.getUniqueId());
                        var ownerB = b == null ? null : manager.factions().claimOwnerAt(b);
                        if (ownerB == null || a == null) { sender.sendMessage("§cMark B must be on another faction's claim."); return true; }
                        String type = switch (args[2].toLowerCase()) {
                            case "commission" -> "COMMISSION";
                            case "extension" -> "EXTENSION";
                            case "transit" -> "TRANSIT";
                            default -> null;
                        };
                        if (type == null) { sender.sendMessage("Usage: /npc transport request commission|extension|transit"); return true; }
                        double offer = type.equals("COMMISSION") ? 100 : type.equals("EXTENSION") ? 150 : 50;
                        String err = manager.createInfraRequest(p, type, ownerB.id(), offer,
                                com.argutus.npcs.build.BuildEngine.locRef(a), com.argutus.npcs.build.BuildEngine.locRef(b), "ROAD");
                        sender.sendMessage(err == null ? "§aRequest sent to " + ownerB.name() + " (offer escrowed)." : "§c" + err);
                    }
                    default -> sender.sendMessage("Usage: /npc transport [mark a|b | build road|bridge|tunnel|subway|sea|port | request commission|extension|transit] — no args opens the panel");
                }
            }
            case "route" -> {
                // §67 (1.5.25, V-10): route management as text — the Transport panel's route actions.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2 || args[1].equalsIgnoreCase("list")) {
                    // §67 addendum 3 (1.5.28, FA-6): the Transport panel shows the
                    // route list only to faction members — the text leg adopts the
                    // same restriction (stricter leg wins); members see all routes.
                    if (!manager.factions().available() || manager.factions().factionOf(p.getUniqueId()) == null) {
                        sender.sendMessage("§7The route network is a faction matter — join a faction to see it.");
                        return true;
                    }
                    boolean any = false;
                    for (Map<String, Object> route : manager.town().routes) {
                        any = true;
                        String rid = String.valueOf(route.get("id"));
                        double toll = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
                        sender.sendMessage("§e" + rid.substring(0, Math.min(8, rid.length()))
                                + " §7" + route.get("mode") + " — " + route.get("faction-name") + " · " + route.get("state")
                                + " · toll " + (toll < 0 ? "default (half cap)" : String.valueOf((long) toll)));
                    }
                    if (!any) sender.sendMessage("§7No routes yet — build one with /npc transport.");
                    return true;
                }
                Map<String, Object> route = null;
                if (args.length >= 3) for (Map<String, Object> cand : manager.town().routes)
                    if (String.valueOf(cand.get("id")).startsWith(args[2])) { route = cand; break; }
                if (route == null) { sender.sendMessage("Usage: /npc route list | toll <id> | convert <id> | ship <id> sloop|schooner|galleon | blockade <id>"); return true; }
                switch (args[1].toLowerCase()) {
                    case "toll" -> { String err = manager.cycleToll(p, route); sender.sendMessage(err == null ? "§aToll updated." : "§c" + err); }
                    case "convert" -> { String err = manager.convertRoute(p, route); sender.sendMessage(err == null ? "§aConversion started — the tunnel stays open while builders work." : "§c" + err); }
                    case "blockade" -> { String err = manager.blockadeRoute(p, route); sender.sendMessage(err == null ? "§aDone." : "§c" + err); }
                    case "ship" -> {
                        // §67 addendum (1.5.26, NEW-3): ownership AND NEEDS_SHIP state are
                        // judged in the manager (commissionShip) — the same gate the GUI leg runs.
                        if (args.length < 4) { sender.sendMessage("Usage: /npc route ship <id> sloop|schooner|galleon"); return true; }
                        int tier = switch (args[3].toLowerCase()) { case "sloop" -> 0; case "schooner" -> 1; case "galleon" -> 2; default -> -1; };
                        if (tier < 0) { sender.sendMessage("Tiers: sloop | schooner | galleon"); return true; }
                        String err = manager.commissionShip(p, route, tier);
                        sender.sendMessage(err == null ? "§aShip laid down — builders consume the bill from the material chest." : "§c" + err);
                    }
                    default -> sender.sendMessage("Usage: /npc route list | toll <id> | convert <id> | ship <id> sloop|schooner|galleon | blockade <id>");
                }
            }
            case "prisoners" -> {
                // §67 (1.5.25, V-12): the Prisoners panel as text — the same manager calls the buttons make.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { hub.openPrisoners(p); return true; }
                switch (args[1].toLowerCase()) {
                    case "list" -> {
                        boolean any = false;
                        for (NpcRecord r : manager.records()) {
                            Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
                            if (entry == null) continue;
                            boolean held = manager.isHolder(p, entry);
                            boolean mine = manager.isOriginSide(p, r);
                            if (!held && !mine) continue;
                            any = true;
                            sender.sendMessage("§e" + r.name() + " §7— " + (held ? "held by you" : "yours, held abroad") + " · " + r.role()
                                    + (Boolean.TRUE.equals(entry.get("thrall")) ? " · THRALL" : "")
                                    + (Boolean.TRUE.equals(entry.get("domestic")) ? " · domestic jail" : "")
                                    + " · ransom " + (long) manager.ransomPrice(r, entry)
                                    + " · labor credit " + (long) ((Number) entry.getOrDefault("laborCredit", 0.0)).doubleValue());
                        }
                        if (!any) sender.sendMessage("§7No prisoners — captures happen in declared wars (policy: CAPTURE).");
                    }
                    case "policy" -> { manager.setWarPolicy(p); sender.sendMessage("§eWar policy: " + manager.warPolicyOf(p)); }
                    case "jail" -> {
                        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                        if (f == null) { sender.sendMessage("Jails belong to factions."); return true; }
                        var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                        manager.build().startProject(f, "JAIL", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                        sender.sendMessage("§aJAIL project queued.");
                    }
                    case "work", "release", "execute", "thrall", "acceptswap", "ransom" -> {
                        if (args.length < 3) { sender.sendMessage("Usage: /npc prisoners " + args[1].toLowerCase() + " <prisoner name>"); return true; }
                        String pname = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                        NpcRecord r = prisonerByName(pname);
                        if (r == null) { sender.sendMessage("No prisoner named " + pname + "."); return true; }
                        String err = null;
                        switch (args[1].toLowerCase()) {
                            case "work" -> err = manager.togglePrisonerWork(p, r);
                            case "release" -> err = manager.releasePrisonerBy(p, r);
                            case "thrall" -> err = manager.makeThrall(p, r);
                            case "acceptswap" -> err = manager.acceptSwap(p, r);
                            case "ransom" -> err = manager.payRansom(p, r);
                            case "execute" -> {
                                // Two-step — the GUI's arm-and-confirm discipline, in text form.
                                if (!r.id().toString().equals(pendingExecute.get(p.getUniqueId()))) {
                                    pendingExecute.put(p.getUniqueId(), r.id().toString());
                                    sender.sendMessage("§cExecute " + r.name() + "? The worst atrocity class: +2 infamy, full reparation. Run it again to confirm.");
                                    return true;
                                }
                                pendingExecute.remove(p.getUniqueId());
                                err = manager.executePrisoner(p, r);
                            }
                        }
                        sender.sendMessage(err == null ? "§aDone." : "§c" + err);
                    }
                    case "swap" -> {
                        if (args.length < 4) { sender.sendMessage("Usage: /npc prisoners swap <your prisoner> <their prisoner>"); return true; }
                        NpcRecord mine = null, theirs = null;
                        for (int split = args.length - 1; split >= 3 && mine == null; split--) {
                            NpcRecord a = prisonerByName(String.join(" ", Arrays.copyOfRange(args, 2, split)));
                            NpcRecord b = prisonerByName(String.join(" ", Arrays.copyOfRange(args, split, args.length)));
                            if (a != null && b != null) { mine = a; theirs = b; }
                        }
                        if (mine == null) { sender.sendMessage("Could not resolve both prisoner names."); return true; }
                        String err = manager.proposeSwap(p, mine, theirs);
                        sender.sendMessage(err == null ? "§aSwap proposed." : "§c" + err);
                    }
                    default -> sender.sendMessage("Usage: /npc prisoners [list|policy|jail|work <name>|release <name>|execute <name>|thrall <name>|swap <mine> <theirs>|acceptswap <name>|ransom <name>]");
                }
            }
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
                else if (args.length >= 2 && args[1].equalsIgnoreCase("list")) {
                    // §67 (1.5.25, V-21): both boards + the infrastructure queue, with ids.
                    if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                    boolean any = false;
                    for (var q : manager.town().citizenRequests) {
                        any = true;
                        sender.sendMessage("§e" + q.get("id") + " §7" + q.get("name") + ("PILGRIMAGE".equals(String.valueOf(q.get("kind"))) ? " seeks PILGRIMAGE to " + q.get("site") : " wants " + q.get("item"))
                                + " · deliver " + q.get("qty") + " x " + q.get("item") + " · reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue());
                    }
                    for (var q : manager.town().shadowBoard) {
                        any = true;
                        sender.sendMessage("§8" + q.get("id") + " §7Anonymous wants " + q.get("item") + " x" + q.get("qty")
                                + " · posted reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue() + " (no escrow protection)");
                    }
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    for (var q : manager.town().infRequests) {
                        boolean incoming = f != null && f.id().toString().equals(String.valueOf(q.get("target")));
                        boolean outgoing = f != null && f.id().toString().equals(String.valueOf(q.get("requester")));
                        if (!incoming && !outgoing) continue;
                        any = true;
                        sender.sendMessage("§e" + q.get("id") + " §7" + q.get("type") + " — " + q.get("state") + " · " + (incoming ? "incoming" : "outgoing")
                                + " · offer " + (long) ((Number) q.getOrDefault("offer", 0.0)).doubleValue());
                    }
                    if (!any) sender.sendMessage("§7Both boards are empty.");
                    sender.sendMessage("§7Deliver: /npc requests deliver <id> · Decide infrastructure: /npc requests approve|deny <id>");
                }
                else if (args.length >= 3 && args[1].equalsIgnoreCase("deliver")) {
                    // §67 (V-21): deliver a posting by id — which board holds it decides the kind.
                    if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                    String id = args[2];
                    Boolean shadow = null;
                    for (var q : manager.town().citizenRequests) if (id.equals(String.valueOf(q.get("id")))) shadow = false;
                    if (shadow == null) for (var q : manager.town().shadowBoard) if (id.equals(String.valueOf(q.get("id")))) shadow = true;
                    if (shadow == null) { sender.sendMessage("No posting with that id — /npc requests list shows them."); return true; }
                    String err = manager.claimRequest(p, id, shadow);
                    sender.sendMessage(err == null ? "§aDelivered — reward paid." : "§e" + err);
                }
                else if (args.length >= 3 && (args[1].equalsIgnoreCase("approve") || args[1].equalsIgnoreCase("deny"))) {
                    // §67 (V-11): infrastructure requests — approve/deny by id.
                    if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                    boolean approve = args[1].equalsIgnoreCase("approve");
                    String err = manager.resolveInfraRequest(p, args[2], approve);
                    sender.sendMessage(err == null ? (approve ? "§aApproved." : "§aDenied — escrow refunded.") : "§c" + err);
                }
                else if (sender instanceof Player p) hub.openRequests(p); else sender.sendMessage("Players only.");
            }
            case "health" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                // §67 (1.5.25, V-23): the plague toggles as text — same plague-state writes the panel makes.
                if (args.length >= 2 && (args[1].equalsIgnoreCase("quarantine") || args[1].equalsIgnoreCase("care"))) {
                    var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
                    String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
                    Map<String, Object> st = manager.town().plague.get(key);
                    if (st == null || !Boolean.TRUE.equals(st.get("active"))) { sender.sendMessage("No active outbreak — the toggles exist only while plague is active."); return true; }
                    String field = args[1].equalsIgnoreCase("quarantine") ? "quarantine" : "care";
                    st.put(field, !Boolean.TRUE.equals(st.get(field)));
                    manager.save();
                    sender.sendMessage("§a" + (field.equals("quarantine") ? "Quarantine" : "Care priority") + ": " + (Boolean.TRUE.equals(st.get(field)) ? "ON" : "OFF"));
                    return true;
                }
                hub.openHealth(p);
            }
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
                    // §67 (V-19): the painting lives in the manager now — the Family panel's Claim shield runs the same code.
                    String err = manager.paintArmsShield(p);
                    sender.sendMessage(err == null ? "§aYour arms are on a shield." : "§c" + err);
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
            default -> sender.sendMessage("Usage: /npc project <list|propose|approve|pause|resume|abandon|demolish|rededicate|supplier|contractor|status>");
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
        // §47 amendment (1.5.12): run the §46 DECISIONS-ONLY pass on demand — admin, console-safe
        // (Tyler order 2026-11-29: "Run the decision now"). Same entry + gates as the scheduled passes;
        // stamps no watermark, so the scheduled pass still runs.
        if (args.length >= 2 && args[1].equalsIgnoreCase("runpass")) {
            if (!sender.hasPermission("argutusnpcs.admin")) { sender.sendMessage("Admin only."); return; }
            String factionName = args.length >= 3 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : null;
            String actor = sender instanceof Player rp ? rp.getName() : "console";
            manager.runManualDecisionsPass(factionName, actor).forEach(sender::sendMessage);
            return;
        }
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only (console-safe: /npc director status, /npc director runpass [faction])."); return; }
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
            case "approveannex" -> {
                // §49 (1.5.14): leader approval of the head Director annex proposal — every gate re-checked at execution; a stale proposal lapses instead of executing.
                if (!leader) { sender.sendMessage("Annexation is the leader's signature — only the leader approves."); return; }
                String err = manager.towns().approveAnnexProposal(p);
                sender.sendMessage(err == null ? "Annexation approved — the town, its citizens and its stores are yours." : err);
            }
            case "denyannex" -> {
                if (!leader) { sender.sendMessage("Only the faction leader denies annexations."); return; }
                String err = manager.towns().denyAnnexProposal(p);
                sender.sendMessage(err == null ? "Annex proposal denied and dropped." : err);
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
                if (args.length < 3) { sender.sendMessage("Usage: /npc director autoplot on|off — VICEROY only; picks plots inside owned claims first (trees are fine — site prep fells them), and only if none passes, claims the nearest suitable unclaimed plot for it (§47). Now: " + (entry.autoPlot ? "ON" : "OFF")); return; }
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
                    // §67 addendum 3 (1.5.28, FA-2): the leader gate lives in the
                    // manager now (setTownAi) — its refusal sentence is this leg's own.
                    String err = manager.towns().setTownAi(town, f, p.getUniqueId(), on, p.getName());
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
                String err = manager.towns().setTownAiAsAdmin(found, on, sender.getName());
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
            default -> sender.sendMessage("Usage: /npc director [mandate|posture|target|budget|briefing|log|approveclaim|approveannex|denyannex|undo|statecompany|plan|autoplot|autoplan|autochest|terraform|awaywork|ai|status]");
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
        if (args.length < 2) {
            // §67 (V-03): the GUI Politics panel leads with the contribution math
            // for NPC-faction members — the text door shows the same stack.
            var pf = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (pf != null && manager.phase9().isNpcFaction(pf.id().toString())) manager.standingLines(p).forEach(sender::sendMessage);
            manager.politicsLines(p).forEach(sender::sendMessage);
            return;
        }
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
                    sender.sendMessage("Recorded. " + args[2] + "'s contribution is now " + manager.contributionOf(me) + " (full math in their /npc politics).");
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
        s.sendMessage("/npc company hire|fire <name> — employ YOUR worker or one of YOUR faction's people by YOUR company, or release an employee back to your faction (§76; CEO only; two-step confirm)");
        s.sendMessage("/npc company director on|off — let a Director auto-run YOUR company's NPC workforce on the daily beat (§78; CEO only; default off)");
        s.sendMessage("/npc cure <name> — cure an NPC who was turned into a zombie villager (§77; admin, owner, faction leader or company CEO)");
        s.sendMessage("/npc list — your NPCs at a glance (the GUI roster: yours, alive)");
        s.sendMessage("/npc company sitebuild [office] — (§80) a company CEO orders the company's industry site, or its corporate office");
        s.sendMessage("/npc company staff — (§86) open the Company Staff window: your companies' NPC employees, their zones and work (CEO only)");
        s.sendMessage("/npc payroll — daily wages, purses, totals (the Payroll panel as text)");
        s.sendMessage("/npc bed|zone|chest|recall|fire <name> — the NPC detail actions: bed/zone at your feet, chest you look at, recall to you, dismiss");
        s.sendMessage("/npc town [cancelproject|approvecompany <industry>|memorials|departures] — the Town & Roads panel as text");
        s.sendMessage("/npc store [material|food|plot|prison|cancelmode] — designate your stores (the Stores panel as text)");
        s.sendMessage("/npc designate <type> · /npc point <name> — use YOUR build as a school/prison/temple/…; points feed its checklist");
        s.sendMessage("/npc transport [mark a|b | build road|bridge|tunnel|subway|sea|port | request commission|extension|transit] — the Transport panel as text");
        s.sendMessage("/npc route list|toll <id>|convert <id>|ship <id> <tier>|blockade <id> — route management as text");
        s.sendMessage("/npc prisoners [list|policy|jail|work|release|execute|thrall|swap|acceptswap|ransom] — the Prisoners panel as text (execute is two-step)");
        s.sendMessage("/npc requests list|deliver <id>|approve <id>|deny <id> — the request boards as text (deliver citizen/shadow postings; approve/deny infrastructure)");
        s.sendMessage("/npc health [quarantine|care] — town health; the toggles flip during an active outbreak");
        s.sendMessage("/npc transport|prisoners|family|requests|health — the v1.1 panels (also in the hub)");
        s.sendMessage("/npc project <list|propose|approve|pause|resume|abandon|demolish|rededicate|supplier|contractor|status> — Great Projects (§30)");
        s.sendMessage("/npc requests pilgrimage <citizen> [site] — file a citizen pilgrimage request (§F13.11)");
        s.sendMessage("/npc season — current season state");
        s.sendMessage("/npc marry <citizen> — marry any adult NPC (they keep their job + become Ambassador); /npc heir <child> — designate your heir");
        s.sendMessage("/npc ambassador appoint <citizen> <faction> | expel <citizen> — the diplomatic service; /npc transfers — foreign-spouse approvals");
        s.sendMessage("/npc propose <player> · /npc accept · /npc divorce — player-player marriage; /npc dynasty — your house's line");
        s.sendMessage("/npc foster <child> <faction> · /npc foster approve <child> — fosterage; /npc heraldry [shield] — your line's arms");
        s.sendMessage("/npc road a|b — mark a road between two points (faction)");
        s.sendMessage("/npc info — counts; /npc daily — admin: run the 04:00 processing now");
        s.sendMessage("/npc director — the Faction Director panel as text: mandate|posture|target|budget|briefing|log|approveclaim|approveannex|denyannex|undo|statecompany|plan|autoplot|autoplan|autochest|terraform|awaywork|ai <town> on|off|status");
        s.sendMessage("/npc director runpass [faction] — admin: run the decisions-only Director pass NOW (no economy beats; the scheduled passes still run)");
        s.sendMessage("/npc factions — NPC-faction overview (seeded factions, stage, population); /npc factions seed — admin seeding check");
        s.sendMessage("/npc standing — your standing: infamy, outlaw status, reparation debt, bounties, your faction's Dread/tier/pull (the Standing panel as text; contribution math lives in /npc politics)");
        s.sendMessage("/npc vote [cast <ballot-id> <option>] — open ballots in your NPC faction (§25.10; one ballot, changeable, abstention is the default)");
        s.sendMessage("/npc politics — your faction's politics page; propose war|alliance <detail> (officers), decide <request-id> approve|deny (officers), abdicate (graduated leader), support <faction> <amount>, recognize|mediate <faction>, status (console-safe)");
        s.sendMessage("/npc ideology [view <faction>] — sympathy, movements, defenses; campaign <faction> [ideology], stop <faction>, defense counter|borders|censorship|purge ...");
        s.sendMessage("/npc spy — your espionage network (§25.11, leader/officer): plant <citizen> <faction> · recall <citizen> · mission <citizen> observe|steal-funds|steal-documents|sabotage|boost · reports · report <faction> · sweep <amount/day> · status (console-safe). NO assassination mission exists.");
        s.sendMessage("/npc merc — the mercenary board (§29; full surface on /merc: board|hire|join|found|band|status). UNPAID = THEY LEAVE.");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "hire", "list", "release", "company", "cure", "baker", "road", "info", "daily", "gazette",
                "transport", "route", "prisoners", "family", "requests", "health", "season", "director", "factions", "toggle",
                "standing", "payroll", "town", "store", "designate", "point", "bed", "zone", "chest", "recall", "fire",
                "vote", "politics", "ideology", "spy", "merc", "company",
                "marry", "heir", "ambassador", "transfers", "propose", "accept", "divorce", "dynasty", "foster", "heraldry", "project", "building");
        if (args.length == 2 && args[0].equalsIgnoreCase("company")) return List.of("hire", "fire", "director", "sitebuild", "staff");
        if (args.length == 3 && args[0].equalsIgnoreCase("company") && args[1].equalsIgnoreCase("sitebuild")) return List.of("office");
        if (args.length == 2 && args[0].equalsIgnoreCase("spy")) return List.of("plant", "recall", "mission", "reports", "report", "sweep", "status");
        if (args.length == 4 && args[0].equalsIgnoreCase("spy") && args[1].equalsIgnoreCase("mission")) return List.of("observe", "steal-funds", "steal-documents", "sabotage", "boost");
        if (args.length == 2 && args[0].equalsIgnoreCase("vote")) return List.of("cast");
        if (args.length == 2 && args[0].equalsIgnoreCase("politics")) return List.of("propose", "decide", "abdicate", "support", "recognize", "mediate", "record", "status");
        if (args.length == 3 && args[0].equalsIgnoreCase("politics") && args[1].equalsIgnoreCase("propose")) return List.of("war", "alliance");
        if (args.length == 4 && args[0].equalsIgnoreCase("politics") && args[1].equalsIgnoreCase("record")) return List.of("contracts", "materials", "caravans", "defense");
        if (args.length == 2 && args[0].equalsIgnoreCase("ideology")) return List.of("view", "campaign", "stop", "defense");
        if (args.length == 3 && args[0].equalsIgnoreCase("ideology") && args[1].equalsIgnoreCase("defense")) return List.of("counter", "borders", "censorship", "purge");
        if (args.length == 2 && args[0].equalsIgnoreCase("director")) return List.of("mandate", "posture", "target", "budget", "briefing", "log", "approveclaim", "approveannex", "denyannex", "undo", "statecompany", "plan", "autoplot", "autoplan", "autochest", "terraform", "awaywork", "ai", "status", "runpass");
        if (args.length == 3 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("runpass")
                && sender.hasPermission("argutusnpcs.admin") && manager.factions().available())
            return manager.factions().allFactions().stream().map(f -> f.name()).filter(java.util.Objects::nonNull).toList();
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
        // 1.5.27 (PD-5): name/id completions the parsers already accept — spy,
        // politics, ideology and the director plan's template argument offered
        // nothing, so the typed doors were undiscoverable by tab.
        if (args.length == 4 && args[0].equalsIgnoreCase("director") && args[1].equalsIgnoreCase("plan") && args[2].equalsIgnoreCase("add"))
            return com.argutus.npcs.logic.GuiSteps.PLAN_TEMPLATES;
        if (args.length == 3 && args[0].equalsIgnoreCase("spy") && sender instanceof Player sp) {
            var sf = manager.factions().available() ? manager.factions().factionOf(sp.getUniqueId()) : null;
            List<String> out = new ArrayList<>();
            switch (args[1].toLowerCase()) {
                case "plant" -> {
                    // plantAgent's own rule: your faction's active adult citizens, not already agents.
                    if (sf != null) for (NpcRecord r : manager.citizensOf(sf.id()))
                        if (r.kind() == NpcKind.CITIZEN && !r.isAgent() && r.state() == com.argutus.npcs.model.NpcState.ACTIVE && !manager.isChild(r)) out.add(r.name());
                }
                case "recall", "mission" -> {
                    if (sf != null) for (NpcRecord r : manager.agentsOf(sf.id())) out.add(r.name());
                }
                case "report" -> {
                    if (manager.factions().available()) for (var o : manager.factions().allFactions()) out.add(o.name());
                }
                default -> { }
            }
            return out;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("spy") && args[1].equalsIgnoreCase("plant") && manager.factions().available()) {
            List<String> out = new ArrayList<>();
            for (var o : manager.factions().allFactions()) out.add(o.name());
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("politics") && sender instanceof Player pp) {
            List<String> out = new ArrayList<>();
            switch (args[1].toLowerCase()) {
                case "decide" -> {
                    // officerDecideRequest's own queue: your faction's citizen requests, by id.
                    var pf = manager.factions().available() ? manager.factions().factionOf(pp.getUniqueId()) : null;
                    if (pf != null) for (var q : manager.town().citizenRequests)
                        if (NpcManager.factionKey(pf.id()).equals(String.valueOf(q.get("ownerKey")))) out.add(String.valueOf(q.get("id")));
                }
                case "support", "recognize", "mediate" -> {
                    // Both parsers resolve NPC-faction names (shadow books excluded, as /npc politics status excludes them).
                    for (var e : manager.phase9().npcFactions.values()) if (!e.factionId.startsWith("shadow:")) out.add(e.name);
                }
                default -> { }
            }
            return out;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("politics") && args[1].equalsIgnoreCase("decide")) return List.of("approve", "deny");
        if (args.length == 3 && args[0].equalsIgnoreCase("ideology")
                && List.of("view", "campaign", "stop").contains(args[1].toLowerCase()) && manager.factions().available()) {
            List<String> out = new ArrayList<>();
            for (var o : manager.factions().allFactions()) out.add(o.name());
            return out;
        }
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
        if (args.length == 3 && args[0].equalsIgnoreCase("company") && args[1].equalsIgnoreCase("director")) return List.of("on", "off");
        if (args.length == 3 && args[0].equalsIgnoreCase("company") && sender instanceof Player p) {
            // §76: hire offers the CEO's pools (household workers, his faction's citizens);
            // fire offers his own company's employees.
            List<String> out = new ArrayList<>();
            boolean firing = args[1].equalsIgnoreCase("fire");
            var cf = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            var co = manager.companies().available() ? manager.companies().companyOf(p.getUniqueId()) : null;
            for (NpcRecord r : manager.records()) {
                if (firing) {
                    if (co != null && r.ownerType() == com.argutus.npcs.model.OwnerType.COMPANY && r.ownerId().equals(co.id().toString())) out.add(r.name());
                } else {
                    boolean own = r.ownerType() == com.argutus.npcs.model.OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString());
                    boolean citizen = cf != null && r.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && r.ownerId().equals(cf.id().toString());
                    if (own || citizen) out.add(r.name());
                }
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("cure")) {
            // §77: the cure resolves ANY record by name (standing is judged at the cure itself).
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records()) out.add(r.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("road")) return List.of("a", "b");
        if (args.length == 2 && args[0].equalsIgnoreCase("project")) return List.of("list", "propose", "approve", "pause", "resume", "abandon", "demolish", "rededicate", "supplier", "contractor", "status");
        if (args.length == 3 && args[0].equalsIgnoreCase("project") && args[1].equalsIgnoreCase("propose")) return List.of("road", "walls", "cathedral", "harbor", "aqueduct_granary", "hall", "great_work");
        if (args.length == 2 && args[0].equalsIgnoreCase("requests")) return List.of("pilgrimage", "list", "deliver", "approve", "deny");
        if (args.length == 3 && args[0].equalsIgnoreCase("requests") && args[1].equalsIgnoreCase("pilgrimage")) {
            // 1.5.27 (PD-2): the parser resolves ANY record by name (and the GUI
            // picker iterates them all) — completion offers the same full set.
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records()) out.add(r.name());
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("requests") && args[1].equalsIgnoreCase("deliver")) {
            List<String> out = new ArrayList<>();
            for (var q : manager.town().citizenRequests) out.add(String.valueOf(q.get("id")));
            for (var q : manager.town().shadowBoard) out.add(String.valueOf(q.get("id")));
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("requests") && (args[1].equalsIgnoreCase("approve") || args[1].equalsIgnoreCase("deny"))) {
            List<String> out = new ArrayList<>();
            for (var q : manager.town().infRequests) out.add(String.valueOf(q.get("id")));
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("building")) return List.of("register");
        // §67 (1.5.25, V-54): name/id completions for the family, detail, transport and route families.
        if (args.length == 2 && args[0].equalsIgnoreCase("town")) return List.of("cancelproject", "approvecompany", "memorials", "departures");
        if (args.length == 3 && args[0].equalsIgnoreCase("town") && args[1].equalsIgnoreCase("approvecompany") && sender instanceof Player p) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            return f == null ? List.of() : manager.pendingApprovals(f.id());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("store")) return List.of("material", "food", "plot", "prison", "cancelmode");
        if (args.length == 2 && args[0].equalsIgnoreCase("designate"))
            return List.of("school", "prison", "jail", "temple", "shrine", "cathedral", "port", "warehouse", "hospital", "tavern",
                    // §68 (1.5.34, S9): the designate panel's two new types.
                    "apartment_block", "rulers_seat",
                    // §69 (1.5.34, L2): the hotel joins the designate family.
                    "hotel");
        if (args.length == 2 && args[0].equalsIgnoreCase("point")) {
            java.util.Set<String> pts = new java.util.TreeSet<>();
            for (String t : List.of("SCHOOL", "PRISON", "JAIL", "TEMPLE", "SHRINE", "CATHEDRAL", "PORT", "WAREHOUSE", "HOSPITAL", "TAVERN", "RULERS_SEAT"))
                pts.addAll(com.argutus.npcs.logic.BuildingValidator.requiredPoints(t));
            return new ArrayList<>(pts);
        }
        if (args.length == 2 && List.of("bed", "zone", "chest", "recall", "fire").contains(args[0].toLowerCase()) && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            for (NpcRecord r : hub.visibleTo(p)) out.add(r.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("transport")) return List.of("mark", "build", "request");
        if (args.length == 3 && args[0].equalsIgnoreCase("transport") && args[1].equalsIgnoreCase("mark")) return List.of("a", "b");
        if (args.length == 3 && args[0].equalsIgnoreCase("transport") && args[1].equalsIgnoreCase("build")) return List.of("road", "bridge", "tunnel", "subway", "sea", "port");
        if (args.length == 3 && args[0].equalsIgnoreCase("transport") && args[1].equalsIgnoreCase("request")) return List.of("commission", "extension", "transit");
        if (args.length == 2 && args[0].equalsIgnoreCase("route")) return List.of("list", "toll", "convert", "ship", "blockade");
        if (args.length == 3 && args[0].equalsIgnoreCase("route") && !args[1].equalsIgnoreCase("list")) {
            List<String> out = new ArrayList<>();
            for (Map<String, Object> route : manager.town().routes) {
                String rid = String.valueOf(route.get("id"));
                out.add(rid.substring(0, Math.min(8, rid.length())));
            }
            return out;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("route") && args[1].equalsIgnoreCase("ship")) return List.of("sloop", "schooner", "galleon");
        if (args.length == 2 && args[0].equalsIgnoreCase("prisoners")) return List.of("list", "policy", "jail", "work", "release", "execute", "thrall", "swap", "acceptswap", "ransom");
        if (args.length == 3 && args[0].equalsIgnoreCase("prisoners")
                && List.of("work", "release", "execute", "thrall", "swap", "acceptswap", "ransom").contains(args[1].toLowerCase())) {
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records())
                if (manager.town().prisoners.containsKey(r.id().toString())) out.add(r.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("health")) return List.of("quarantine", "care");
        if (args.length == 2 && args[0].equalsIgnoreCase("marry")) {
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records()) {
                if (r.kind() != NpcKind.CITIZEN && r.kind() != NpcKind.WORKER) continue;
                if (!r.partnerId().isBlank() || manager.isChild(r) || manager.isElder(r)) continue;
                if (r.state() == com.argutus.npcs.model.NpcState.DEAD || r.state() == com.argutus.npcs.model.NpcState.QUIT) continue;
                out.add(r.name());
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("heir")) {
            List<String> out = new ArrayList<>();
            for (NpcRecord r : manager.records()) if (r.playerLineage()) out.add(r.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("ambassador")) return List.of("appoint", "expel");
        if (args.length == 3 && args[0].equalsIgnoreCase("ambassador") && args[1].equalsIgnoreCase("appoint") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (f != null) for (NpcRecord r : manager.records())
                if (r.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && r.ownerId().equals(f.id().toString())) out.add(r.name());
            return out;
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("ambassador") && args[1].equalsIgnoreCase("appoint") && manager.factions().available()) {
            List<String> out = new ArrayList<>();
            for (var o : manager.factions().allFactions()) out.add(o.name());
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("ambassador") && args[1].equalsIgnoreCase("expel") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (f != null) for (NpcRecord r : manager.records())
                if (r.ambassadorTo().equals(f.id().toString())) out.add(r.name());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("transfers")) return List.of("approve");
        if (args.length == 3 && args[0].equalsIgnoreCase("transfers") && args[1].equalsIgnoreCase("approve")) {
            List<String> out = new ArrayList<>();
            for (String id : manager.town().marriageTransfers.keySet()) {
                var r = manager.recordById(id);
                if (r != null) out.add(r.name());
            }
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("propose") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            for (Player o : manager.plugin().getServer().getOnlinePlayers())
                if (!o.getUniqueId().equals(p.getUniqueId())) out.add(o.getName());
            return out;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("foster") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            out.add("approve");
            String me = "player:" + p.getUniqueId();
            for (NpcRecord r : manager.records())
                if ((me.equals(r.parentA()) || me.equals(r.parentB())) && manager.isChild(r)) out.add(r.name());
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("foster") && args[1].equalsIgnoreCase("approve") && sender instanceof Player p) {
            List<String> out = new ArrayList<>();
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            if (f != null) for (var e : manager.town().fosterRequests.entrySet()) {
                if (!e.getValue().equals(f.id().toString())) continue;
                var r = manager.recordById(e.getKey());
                if (r != null) out.add(r.name());
            }
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("foster") && !args[1].equalsIgnoreCase("approve") && manager.factions().available()) {
            List<String> out = new ArrayList<>();
            for (var o : manager.factions().allFactions()) out.add(o.name());
            return out;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("project")
                && List.of("approve", "pause", "resume", "abandon", "demolish", "rededicate", "supplier", "contractor").contains(args[1].toLowerCase())) {
            List<String> out = new ArrayList<>();
            for (var r : manager.projects().projects.values()) out.add(r.id.substring(0, Math.min(8, r.id.length())));
            return out;
        }
        return List.of();
    }
}
