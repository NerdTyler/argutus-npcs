package com.argutus.npcs.command;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.TownManager;
import com.argutus.npcs.gui.TownHub;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.logic.TownNameMath;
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
    private final Map<UUID, String> pending = new HashMap<>(); // player -> "found:<name>" / "dissolve:<townId>" / "rename:<townId>:<newName>" (§48) / "annex:<townId>" (§49)
    private final Map<UUID, String> upgradeArm = new HashMap<>(); // §68 (1.5.34): player -> townId armed for the apartment-upgrade confirm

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
                sender.sendMessage("§e" + (t.capital ? "★ " : "") + t.name + " §7— " + f.name() + (t.capital ? " §7· §6capital" : ""));
                sender.sendMessage("§7Tier: §f" + towns.townTier(t) + " §7· citizens §f" + towns.citizensOfTown(t).size()
                        + " §7· center §f" + (t.centerRef.isBlank() ? "unmarked" : t.centerRef));
                sender.sendMessage("§7Mayor: §f" + towns.mayorLine(t, f));
                // §68 (1.5.34, §3): the seat readout rides beside the mayor line
                // (the TownHub town detail prints the same line from the same call).
                String seatLine = manager.seatLine(t, f);
                if (seatLine != null) sender.sendMessage("§7" + seatLine);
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
                // §71 (1.5.34): the COMPANY roll beside it — one provider (companyDonorRollLines), both legs.
                List<String> companyRoll = manager.companyDonorRollLines(f.id());
                if (!companyRoll.isEmpty()) {
                    sender.sendMessage("§7Company Roll of Honour:");
                    companyRoll.stream().limit(10).forEach(line -> sender.sendMessage("§f" + line));
                    if (companyRoll.size() > 10) sender.sendMessage("§7…and " + (companyRoll.size() - 10) + " more");
                }
                // §72 (1.5.34): the merged Contributions reading under the rolls — one provider
                // (contributionRollLines), both legs: players and companies in one value ordering.
                List<String> contributions = manager.contributionRollLines(f.id());
                if (!contributions.isEmpty()) {
                    sender.sendMessage("§7Contributions:");
                    contributions.stream().limit(10).forEach(line -> sender.sendMessage("§f" + line));
                    if (contributions.size() > 10) sender.sendMessage("§7…and " + (contributions.size() - 10) + " more");
                }
            }
            case "donate" -> {
                // §72 (1.5.34): the PLAYER coin door — /town donate <town> <amount>, your own
                // purse to the town's faction, booked as contributor standing. Deliberately
                // NOT /donate (that verb acts for the caller's COMPANY, §71).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town donate <town> <amount>"); return true; }
                double amount;
                try { amount = Double.parseDouble(args[args.length - 1]); }
                catch (NumberFormatException e) { sender.sendMessage("Amount must be a number."); return true; }
                Town t = null;
                var ownF = factionOf(p);
                StringBuilder nb = new StringBuilder();
                for (int i = 1; i < args.length - 1; i++) { if (i > 1) nb.append(' '); nb.append(args[i]); }
                String townName = nb.toString();
                if (ownF != null) t = towns.townByName(ownF.id(), townName);
                if (t == null) t = townAnywhere(townName); // foreign generosity books too (§72.9)
                sender.sendMessage(manager.donatePlayer(p, t, amount));
            }
            case "quest" -> {
                // §M/IA-2 (1.5.36, N-1): the ruler's commission leg — full parity with the
                // hub Quest panel (NpcManager.questPanelLines / postManualQuest are the
                // one provider pair both legs call).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length >= 2 && args[1].equalsIgnoreCase("post")) {
                    if (args.length < 4) { sender.sendMessage("Usage: /town quest post <family C1|C2|C3|C4> <reward>"); return true; }
                    double reward;
                    try { reward = Double.parseDouble(args[3]); }
                    catch (NumberFormatException e) { sender.sendMessage("Reward must be a number."); return true; }
                    String err = manager.postManualQuest(p, args[2], reward);
                    sender.sendMessage(err == null
                            ? "§aCommission issued — by decree of your faction: Quest " + args[2].toUpperCase() + " posted to the board, escrow from the town treasury."
                            : "§c" + err);
                    return true;
                }
                for (String line : manager.questPanelLines(p)) sender.sendMessage(line);
                sender.sendMessage("§7/town quest post <family> <reward> — issue the commission.");
            }
            case "needs" -> {
                // §45 (1.5.10): the Town Needs rollup as text — the GUI panel's parity surface.
                Town t = null;
                String factionName = null;
                if (sender instanceof Player p) {
                    var f = factionOf(p);
                    if (f != null) {
                        t = args.length > 1 ? towns.townByName(f.id(), joinFrom(args, 1)) : towns.townById(towns.playerTownId(f.id(), p.getUniqueId()));
                        if (t != null) factionName = f.name();
                    }
                    if (t == null && args.length > 1 && sender.hasPermission("argutusnpcs.admin")) {
                        t = townAnywhere(joinFrom(args, 1)); // admin path: any faction's town, NPC factions included
                        if (t != null) factionName = factionNameOf(t);
                    }
                    if (t == null) {
                        sender.sendMessage(f == null && !sender.hasPermission("argutusnpcs.admin")
                                ? "You are not in a faction." : "No such town. /town list shows yours.");
                        return true;
                    }
                } else {
                    // Console/RCON: name a town, read its needs (the read-only status surface).
                    if (args.length < 2) { sender.sendMessage("Usage: /town needs <town>"); return true; }
                    t = townAnywhere(joinFrom(args, 1));
                    if (t == null) { sender.sendMessage("No such town."); return true; }
                    factionName = factionNameOf(t);
                }
                if (t.village) { // §64: a free village's "needs" are its village briefing, not the faction rollup
                    printVillage(sender, t, sender instanceof Player pv ? factionOf(pv) : null);
                    return true;
                }
                printNeeds(sender, t, factionName);
            }
            case "found" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (!towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader founds towns (v1)."); return true; }
                // §48: a name is REQUIRED and judged before the confirm step —
                // an invalid or duplicate name never reaches the charter.
                String name = TownNameMath.normalize(args.length > 1 ? joinFrom(args, 1) : "");
                String nameErr = towns.townNameError(name, null);
                if (nameErr != null) { sender.sendMessage("§c" + nameErr + " Usage: /town found <name>"); return true; }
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
                    sender.sendMessage("§eRun /town found " + name + " again to confirm.");
                    return true;
                }
                pending.remove(p.getUniqueId());
                Town origin = towns.townForHire(f, p.getLocation());
                String err = towns.dispatchFounding(f, origin, p.getLocation(), name, p.getName());
                sender.sendMessage(err == null ? "§aDone. /town list shows the result." : "§c" + err);
            }
            case "rename" -> {
                // §48: /town rename <town> <new name> — leader-only, two-step,
                // the CAPITAL included (capitals get distinct names).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader renames towns."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town rename <town> <new name>"); return true; }
                // Town names and new names both contain spaces: split at the
                // longest leading run that names one of this faction's towns
                // (exact match preferred, then the usual partial resolution).
                Town t = null;
                String newName = null;
                for (int split = args.length - 1; split >= 2 && t == null; split--) {
                    String cand = joinFrom(args, 1, split);
                    for (Town x : towns.townsOf(f.id())) if (x.name.equalsIgnoreCase(cand)) { t = x; newName = joinFrom(args, split); break; }
                }
                for (int split = args.length - 1; split >= 2 && t == null; split--) {
                    Town x = towns.townByName(f.id(), joinFrom(args, 1, split));
                    if (x != null) { t = x; newName = joinFrom(args, split); }
                }
                if (t == null) { sender.sendMessage("No such town. Usage: /town rename <town> <new name>"); return true; }
                newName = TownNameMath.normalize(newName);
                String nameErr = towns.townNameError(newName, t);
                if (nameErr != null) { sender.sendMessage("§c" + nameErr); return true; }
                if (TownNameMath.sameName(newName, t.name)) { sender.sendMessage(t.name + " is already named '" + newName + "'."); return true; }
                String key = "rename:" + t.id + ":" + newName.toLowerCase();
                if (!key.equals(pending.get(p.getUniqueId()))) {
                    pending.put(p.getUniqueId(), key);
                    sender.sendMessage("§eRename " + t.name + " to '" + newName + "'? Run /town rename " + t.name + " " + newName + " again to confirm.");
                    return true;
                }
                pending.remove(p.getUniqueId());
                String err = towns.renameTown(t, f, p.getUniqueId(), newName, p.getName());
                sender.sendMessage(err == null ? "§a" + newName + " it is." : "§c" + err);
            }
            case "annex" -> {
                // §49: /town annex <town> — leader-only, two-step. The town is
                // resolved GLOBALLY (it belongs to another faction — or to a
                // dead one); every gate is judged fresh at both steps, and
                // again inside annexTown at execution.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (!towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader annexes towns."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /town annex <town>"); return true; }
                Town t = townAnywhere(joinFrom(args, 1));
                if (t == null) { sender.sendMessage("No such town. Usage: /town annex <town>"); return true; }
                String err = towns.annexError(t, f);
                if (err != null) { sender.sendMessage("§c" + err); return true; }
                if (t.village) {
                    // §64: the command shows the village's leaning state FIRST;
                    // the confirm wording names union vs seizure honestly.
                    String vkey = "annex:" + t.id;
                    if (!vkey.equals(pending.get(p.getUniqueId()))) {
                        pending.put(p.getUniqueId(), vkey);
                        printVillage(sender, t, f);
                        sender.sendMessage(manager.villages().consentFor(t, f)
                                ? "§e" + t.name + " leans your way — annex and it joins as a UNION: no unrest, its stock, census and name come with it."
                                : "§e" + t.name + " does not lean your way. Annexing now is SEIZURE: unrest in the village, a seizure in the annals, and the peaceful road closes to " + f.name() + " for good.");
                        sender.sendMessage("§eRun /town annex " + t.name + " again to confirm.");
                        return true;
                    }
                    pending.remove(p.getUniqueId());
                    String vdone = towns.annexTown(t, f, p.getName());
                    sender.sendMessage(vdone == null ? "§a" + t.name + " is yours." : "§c" + vdone);
                    return true;
                }
                String key = "annex:" + t.id;
                if (!key.equals(pending.get(p.getUniqueId()))) {
                    pending.put(p.getUniqueId(), key);
                    sender.sendMessage("§eAnnex " + t.name + " into " + f.name() + "? Its citizens, stores and name come with it; "
                            + "its mayor seat falls vacant. No fee — the war was the price.");
                    sender.sendMessage("§eRun /town annex " + t.name + " again to confirm.");
                    return true;
                }
                pending.remove(p.getUniqueId());
                String done = towns.annexTown(t, f, p.getName());
                sender.sendMessage(done == null ? "§a" + t.name + " is yours. (Rename it with /town rename, if you like.)" : "§c" + done);
            }
            case "village" -> {
                // §64: /town village <name> — the village briefing (also the annex display's text parity).
                if (args.length < 2) { sender.sendMessage("Usage: /town village <village>"); return true; }
                Town t = townAnywhere(joinFrom(args, 1));
                if (t == null || !manager.villages().villageScope(t)) { sender.sendMessage("No such village."); return true; }
                if (t.village) {
                    printVillage(sender, t, sender instanceof Player p ? factionOf(p) : null);
                } else {
                    sender.sendMessage("§e" + t.name + " §7— a town that began as a village, now held by " + factionNameOf(t));
                    sender.sendMessage("§7Culture: §f" + (t.culture.isBlank() ? "blank — it builds in its biome's vernacular" : t.culture + " (copied)"));
                    sender.sendMessage("§7Church: §f" + manager.villages().churchHolderFactionLine(t));
                    sender.sendMessage("§7Standing beds: §f" + t.villageBeds + " §7· houses: §f" + t.villageHouses);
                }
            }
            case "give" -> {
                // §64 MONEY vector: a leader's treasury gift into the village purse.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town give <village> <amount>"); return true; }
                double amount;
                try { amount = Double.parseDouble(args[args.length - 1]); }
                catch (NumberFormatException e) { sender.sendMessage("Usage: /town give <village> <amount>"); return true; }
                Town t = townAnywhere(joinFrom(args, 1, args.length - 1));
                if (t == null || !t.village) { sender.sendMessage("No such free village."); return true; }
                String err = manager.villages().giveMoney(p, t, amount);
                sender.sendMessage(err == null ? "§aGiven. " + t.name + " remembers generosity." : "§c" + err);
            }
            case "givefood" -> {
                // §64 FOOD vector: deliver the edible stack in your main hand into the village food store.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /town givefood <village> [count]"); return true; }
                int count = Integer.MAX_VALUE;
                Town t;
                if (args.length >= 3) {
                    try { count = Integer.parseInt(args[args.length - 1]); t = townAnywhere(joinFrom(args, 1, args.length - 1)); }
                    catch (NumberFormatException e) { t = townAnywhere(joinFrom(args, 1)); }
                } else t = townAnywhere(joinFrom(args, 1));
                if (t == null || !t.village) { sender.sendMessage("No such free village."); return true; }
                String err = manager.villages().giveFood(p, t, count);
                sender.sendMessage(err == null ? "§aDelivered. Sustained generosity is what a village remembers — a single dump fades." : "§c" + err);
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
                String err = towns.dissolveTown(t, f, p.getUniqueId(), p.getName());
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
                    // §67 addendum 3 (1.5.28, FA-5): the GUI picker skips citizens
                    // failing validateCandidate — the text pool applies the same
                    // filter, so both legs present ONE candidate set.
                    for (NpcRecord c : towns.citizensOfTown(t)) {
                        if (towns.validateCandidate(t, f, "N:" + c.id()) != null) continue;
                        sender.sendMessage("§7- " + c.name() + " (citizen, level " + c.level() + ")");
                    }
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
                String err = towns.setTownMandate(t, f, p.getUniqueId(), args[2]);
                sender.sendMessage(err == null ? "§a" + t.name + "'s Director mandate: " + towns.directorFor(t).mandate + "." : "§c" + err);
            }
            case "mandatecap" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null || !towns.isLeader(f, p.getUniqueId())) { sender.sendMessage("Only the faction leader sets mandate caps."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town mandatecap <town> <ADVISOR|STEWARD|VICEROY>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String err = towns.setMandateCap(t, f, p.getUniqueId(), args[2]);
                sender.sendMessage(err == null ? "§a" + t.name + "'s mandate cap: " + t.mandateCap + "." : "§c" + err);
            }
            case "store" -> {
                // §67 (1.5.25, V-07): the town detail's per-town store designation as text —
                // same store map, same values, same chest-at-gaze rule as the panel.
                // §67 addendum (1.5.26, NEW-2): the write goes through the manager's
                // gated designation path (leader or this town's mayor) — the same
                // canManage rule the panel renders under; membership alone no longer suffices.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 3) { sender.sendMessage("Usage: /town store <town> material|food|plot"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                switch (args[2].toLowerCase()) {
                    case "material", "food" -> {
                        var target = p.getTargetBlockExact(6);
                        if (target == null || !(target.getState() instanceof org.bukkit.block.Chest)) { sender.sendMessage("Look at a chest first."); return true; }
                        String err = towns.designateStore(t, f, p.getUniqueId(), args[2].toLowerCase(),
                                com.argutus.npcs.build.BuildEngine.locRef(target.getLocation()));
                        sender.sendMessage(err == null ? "§aDesignated for " + t.name + "." : "§c" + err);
                    }
                    case "plot" -> {
                        String err = towns.designateStore(t, f, p.getUniqueId(), "plot",
                                com.argutus.npcs.build.BuildEngine.locRef(p.getLocation()));
                        sender.sendMessage(err == null ? "§aBuild plot marked for " + t.name + "." : "§c" + err);
                    }
                    default -> sender.sendMessage("Usage: /town store <town> material|food|plot");
                }
            }
            case "startproject" -> {
                // §67 addendum (1.5.26, NEW-1): the town detail's "Approve next project"
                // button as text — the same gated TownManager.startNextProject the panel
                // calls (leader or this town's mayor, judged in the manager).
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /town startproject <town>"); return true; }
                Town t = towns.townByName(f.id(), args[1]);
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String err = towns.startNextProject(t, f, p.getUniqueId());
                sender.sendMessage(err == null ? "§aProject started in " + t.name + "." : "§c" + err);
            }
            case "upgradeapartment" -> {
                // §68 (1.5.34, A4b + §3 parity): the town detail's "Upgrade to
                // apartment block" button as text — the same manager call
                // (NpcManager.upgradeToApartment), the same dip warning, and
                // the same two-step confirm: the first run warns and arms,
                // the second executes.
                if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
                var f = factionOf(p);
                if (f == null) { sender.sendMessage("You are not in a faction."); return true; }
                if (args.length < 2) { sender.sendMessage("Usage: /town upgradeapartment <town>"); return true; }
                Town t = towns.townByName(f.id(), joinFrom(args, 1));
                if (t == null) { sender.sendMessage("No such town."); return true; }
                String armed = upgradeArm.get(p.getUniqueId());
                if (!t.id.equals(armed)) {
                    upgradeArm.put(p.getUniqueId(), t.id);
                    sender.sendMessage("§e" + com.argutus.npcs.logic.SeatMath.UPGRADE_WARNING);
                    sender.sendMessage("§eRun /town upgradeapartment " + t.name + " again to confirm the upgrade.");
                    return true;
                }
                upgradeArm.remove(p.getUniqueId());
                String err = manager.upgradeToApartment(p, t, f);
                sender.sendMessage(err == null
                        ? "§a" + t.name + "'s house plot is now an apartment building site — 6 beds at completion."
                        : "§c" + err);
            }
            default -> help(sender);
        }
        return true;
    }

    /** §45: find a town by name across EVERY faction (exact match first, then partial) — the admin/console resolution for /town needs. */
    private Town townAnywhere(String name) {
        if (name == null || name.isBlank()) return null;
        Town partial = null;
        for (Town t : manager.town().towns) {
            if (t.dissolved) continue;
            if (t.name.equalsIgnoreCase(name)) return t;
            if (partial == null && t.name.toLowerCase().contains(name.toLowerCase())) partial = t;
        }
        return partial;
    }

    private String factionNameOf(Town t) {
        if (t.factionId == null || t.factionId.isBlank()) return "free village"; // §64: never parse a blank faction id
        var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        return f != null ? f.name() : t.factionId;
    }

    /** §64: the free-village briefing — stock, census, culture, church, leaning (text parity for the annex surfaces). */
    private void printVillage(CommandSender sender, Town t, FactionsHook.FactionInfo viewer) {
        var v = manager.villages();
        sender.sendMessage("§e" + t.name + " §7— free village (no faction)");
        sender.sendMessage("§7Beds §f" + t.villageBeds + " §7· houses §f" + t.villageHouses
                + " §7· purse §f" + (long) t.villagePurse + " §7· food store §f" + (long) t.villageFood);
        if (!t.villageCensus.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            t.villageCensus.forEach((k, n) -> { if (n > 0) sb.append(k).append(' ').append(n).append(" · "); });
            if (!sb.isEmpty()) sender.sendMessage("§7Standing: §f" + sb.toString().trim());
        }
        sender.sendMessage(t.culture.isBlank()
                ? "§7Culture: §fblank §7— it copies the ways of whoever holds or neighbours it; it originates nothing"
                : "§7Culture: §f" + t.culture + " §7(copied — villages relay culture, they never mint it)");
        sender.sendMessage("§7Church: §f" + v.churchHolderFactionLine(t));
        if (v.unrestActive(t)) sender.sendMessage("§cUnder seizure unrest — no welcome here yet.");
        if (!t.forceHolder.isBlank()) {
            var fh = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.forceHolder)) : null;
            sender.sendMessage("§7Held by force: §f" + (fh != null ? fh.name() : "?") + " §7(" + t.forceDays + " day(s) holding)");
        }
        for (String line : v.leaningLines(t, viewer)) sender.sendMessage("§7" + line);
    }

    /** §45: the Town Needs rollup in chat — the same three sections the GUI panel shows. Read-only. */
    private void printNeeds(CommandSender sender, Town t, String factionName) {
        var report = manager.townNeedsReport(t);
        sender.sendMessage("§e" + t.name + " — needs §7(" + factionName + ")");
        sender.sendMessage("§7Visitors drawn so far: §f" + manager.tourism().visitorCount(t) + " §7(§63 tourism)");
        sender.sendMessage("§eMaterials:");
        if (report.allProjects().isEmpty()) {
            sender.sendMessage("§7No projects queued or underway for this town.");
        }
        for (var proj : report.allProjects()) {
            sender.sendMessage("§7- §f" + proj.template().replace('_', ' ') + " §7(" + ("ACTIVE".equals(proj.state()) ? "underway" : "queued") + "):");
            if (proj.items().isEmpty()) sender.sendMessage("§7    no materials required");
            for (var need : proj.items()) {
                sender.sendMessage(need.met()
                        ? "§7    " + need.item() + ": have §f" + need.have() + " §7/ need §f" + need.need()
                        : "§7    " + need.item() + ": have §f" + need.have() + " §7/ need §f" + need.need() + " §c— missing " + need.missing());
            }
            // §70 (1.5.34): held entries are named — the same BuildMath.heldLine strings the GUI panel shows.
            for (String heldLine : proj.heldLines()) sender.sendMessage("§e    " + heldLine);
            if (proj.fullyStocked() && !proj.items().isEmpty()) sender.sendMessage("§a    fully stocked");
        }
        sender.sendMessage("§eFood:");
        var food = report.food();
        sender.sendMessage("§7In the food chest: §f" + food.stockUnits() + " §7edible units");
        if (food.dailyConsumption() <= 0) {
            sender.sendMessage("§7No mouths here — no daily drain.");
        } else {
            sender.sendMessage("§7Eaten daily: §f" + (long) food.dailyConsumption() + " §7units · reserve §f"
                    + (food.daysOfReserve() == Integer.MAX_VALUE ? "—" : food.daysOfReserve() + " day(s)")
                    + " §7(Director's target: " + manager.plugin().getConfig().getInt("director.food-reserve-days", 5) + ")");
        }
        if (food.contracts().isEmpty()) sender.sendMessage("§7No food contracts outstanding.");
        for (var ct : food.contracts())
            sender.sendMessage("§7- Contract: §f" + ct.item() + " §7× §f" + ct.remaining() + " §7still to deliver — pays §f" + (long) ct.reward());
        sender.sendMessage("§eMoney:");
        var money = report.money();
        sender.sendMessage(money.treasuryKnown()
                ? "§7Faction treasury: §f" + (long) money.balance()
                : "§7Faction treasury: §funavailable (ArgutusFactions offline)");
        if (money.obligations().isEmpty()) sender.sendMessage("§7Nothing queued against the treasury.");
        for (var ob : money.obligations())
            sender.sendMessage("§7- " + ob.label() + ": §f" + (long) ob.amount());
        if (!money.obligations().isEmpty())
            sender.sendMessage("§7Total obligations: §f" + (long) money.totalObligations());
        if (money.treasuryKnown())
            sender.sendMessage(money.headroom() >= 0
                    ? "§aHeadroom after obligations: §f" + (long) money.headroom()
                    : "§cShortfall: §f" + (long) -money.headroom() + " §c— the treasury cannot cover everything queued");
        sender.sendMessage("§eCare:");
        var care = report.care();
        if (care.hospitalBeds() > 0) {
            sender.sendMessage("§7Hospital: §f" + care.hospitalBeds() + " §7bed(s), §f" + care.hospitalBedsFree() + " §7free"
                    + (care.healerStaffed() ? " §7· healer on staff" : " §7· no healer — unstaffed care only"));
        } else {
            sender.sendMessage("§7Hospital: §fnone standing §7— citizens heal at home, slowly (the settled law)");
        }
        sender.sendMessage(care.templePath()
                ? "§7Temple door: §aopen §7(a priest tends the faithful here)"
                : "§7Temple door: §fclosed §7(no temple with a priest in residence)");
        sender.sendMessage(care.injuredCitizens() > 0
                ? "§cAbed now: §f" + care.injuredCitizens() + " §ccitizen(s) recovering"
                : "§7Abed now: §fnone §7— nobody is injured");
        if (care.tavernPresent()) {
            sender.sendMessage("§7Tavern: " + (care.tavernOpen() ? "§aopen" : "§cclosed today")
                    + " §7· operator " + (care.tavernOperator().isBlank() ? "TOWN" : care.tavernOperator())
                    + " §7— spend, tourism and arrivals run faster through it");
        } else {
            sender.sendMessage("§7Tavern: §fnone standing");
        }
        sender.sendMessage("§eLodging:");
        var lodging = report.lodging();
        if (lodging.hotelStanding()) {
            sender.sendMessage("§7Hotel: §fstanding §7· §f" + lodging.hotelRooms() + " §7guest room(s) · operator "
                    + (lodging.hotelOperator().isBlank() ? "TOWN" : lodging.hotelOperator()));
        } else {
            sender.sendMessage("§7Hotel: §fnone standing §7— visitors lodge at B&Bs or sleep informal");
        }
        if (lodging.bnbCount() > 0) {
            sender.sendMessage("§7B&Bs: §f" + lodging.bnbOpen() + "§7/§f" + lodging.bnbCount() + " §7open tonight"
                    + (lodging.bnbKeepers().isEmpty() ? "" : " §7· kept by " + String.join(", ", lodging.bnbKeepers())));
        } else {
            sender.sendMessage("§7B&Bs: §fnone §7— no householder lets spare rooms here");
        }
        sender.sendMessage("§7Tonight: §f" + lodging.lodgedTonight() + "§7/§f" + lodging.capacity() + " §7room(s) held · guest-nights so far: §f" + lodging.guestNights());
        if (report.allMet()) sender.sendMessage("§aAll needs met for " + t.name + ".");
    }

    private String townLine(Town t, FactionsHook.FactionInfo f) {
        // §48: the capital carries a ★ in chat surfaces (the GUI marks it with a beacon icon + lore).
        return "§7- §e" + (t.capital ? "★ " : "") + t.name + " §7· " + towns.townTier(t) + " · citizens " + towns.citizensOfTown(t).size()
                + " · mayor: §f" + towns.mayorLine(t, f) + (t.capital ? " §8(capital)" : "");
    }

    private void listAll(CommandSender sender) {
        sender.sendMessage("§eAll towns (read-only):");
        for (Town t : manager.town().towns) {
            if (t.dissolved) continue;
            if (t.village) { // §64: a free village has no faction line to print
                sender.sendMessage("§7- §e" + t.name + " §7· FREE VILLAGE · beds " + t.villageBeds + " · purse " + (long) t.villagePurse
                        + (t.culture.isBlank() ? " · culture blank" : " · culture " + t.culture));
                continue;
            }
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
        sender.sendMessage("§7/town needs [town] §7— what a town still needs: materials, food, money (read-only; admins may name any faction's town)");
        sender.sendMessage("§7/town found <name> §7(leader; name required, unique server-wide; two-step — far sites dispatch a guard-escorted party)");
        sender.sendMessage("§7/town rename <town> <new name> §7(leader; two-step; the capital too — §48)");
        sender.sendMessage("§7/town annex <town> §7(leader; two-step; your faction must own the claim under its center — a living faction's capital is never annexable — §49)");
        sender.sendMessage("§7/town village <village> §7— a free village's briefing: stock, census, culture, church, leaning (§64)");
        sender.sendMessage("§7/town give <village> <amount> §7(leader; treasury gift — the MONEY courtship vector) · /town givefood <village> [count] §7(deliver food — the FOOD vector; it decays, sustained giving counts)");
        sender.sendMessage("§7/town dissolve <town> §7(leader; two-step)");
        sender.sendMessage("§7/town assign <npc name> <town> §7(leader / either town's mayor)");
        sender.sendMessage("§7/town mayor <town> · /town candidates <town>");
        sender.sendMessage("§7/town appoint <town> <name> · /town dismiss <town> §7(leader; appointment governments)");
        sender.sendMessage("§7/town vote <town> <candidate> §7(during an open election window)");
        sender.sendMessage("§7/town mandate <town> <level> §7(mayor/leader, up to the cap) · /town mandatecap <town> <level> §7(leader)");
        sender.sendMessage("§7/town store <town> material|food|plot §7(leader / that town's mayor — the town detail's store designation as text)");
        sender.sendMessage("§7/town startproject <town> §7(leader / that town's mayor — start the next fully-stocked project from the town's plan; the panel's Approve next project as text)");
        sender.sendMessage("§7/town upgradeapartment <town> §7(leader / that town's mayor — §68: upgrade a completed house plot to an apartment block in place; two-step, the first run prints the bed-dip warning)");
        sender.sendMessage("§7/town quest [post <family C1|C2|C3|C4> <reward>] §7— the ruler's commissions (§M/IA-2): families + town state, or post one in the faction's name (leader; escrow from the town treasury)");
        sender.sendMessage("§7/town donate <town> <amount> §7— give YOUR OWN coin to a town (§72; books contributor standing — not /donate, which gives company coin, §71). Goods count too: stock the town's material/food chests.");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "list", "info", "needs", "found", "rename", "annex", "village", "give", "givefood", "dissolve", "join", "assign", "mayor",
                "appoint", "dismiss", "candidates", "vote", "mandate", "mandatecap", "store", "startproject", "upgradeapartment", "donate", "quest");
        // §67 (1.5.25, V-54): the argument-level completions.
        if (sender instanceof Player p) {
            var f = factionOf(p);
            if (args.length == 2) {
                List<String> out = new java.util.ArrayList<>();
                switch (args[0].toLowerCase()) {
                    case "info", "needs", "quest", "dissolve", "join", "mayor", "candidates", "dismiss", "rename", "mandate", "mandatecap", "store", "startproject", "upgradeapartment", "appoint", "vote", "donate" -> {
                        if (f != null) for (Town t : towns.townsOf(f.id())) if (!t.dissolved) out.add(t.name);
                    }
                    case "annex" -> {
                        for (Town t : manager.town().towns)
                            if (!t.dissolved && (f == null || !t.factionId.equals(f.id().toString()))) out.add(t.name);
                    }
                    case "village", "give", "givefood" -> {
                        for (Town t : manager.town().towns)
                            if (!t.dissolved && manager.villages().villageScope(t)) out.add(t.name);
                    }
                    case "assign" -> {
                        if (f != null) for (NpcRecord r : manager.records())
                            if (r.ownerType() == com.argutus.npcs.model.OwnerType.FACTION && r.ownerId().equals(f.id().toString())) out.add(r.name());
                    }
                    default -> { }
                }
                return out;
            }
            if (args.length == 3 && f != null) {
                switch (args[0].toLowerCase()) {
                    case "assign" -> {
                        List<String> out = new java.util.ArrayList<>();
                        for (Town t : towns.townsOf(f.id())) if (!t.dissolved) out.add(t.name);
                        return out;
                    }
                    case "appoint", "vote" -> {
                        Town t = towns.townByName(f.id(), args[1]);
                        if (t == null) return List.of();
                        List<String> out = new java.util.ArrayList<>();
                        for (String k : towns.candidateKeys(t, f)) out.add(towns.candidateName(k));
                        if (args[0].equalsIgnoreCase("appoint")) {
                            for (NpcRecord c : towns.citizensOfTown(t)) if (!out.contains(c.name())) out.add(c.name());
                            for (UUID u : manager.factions().playerMembers(f.id()).keySet())
                                if (towns.playerTownId(f.id(), u).equals(t.id)) {
                                    String n = towns.candidateName("P:" + u);
                                    if (!out.contains(n)) out.add(n);
                                }
                        }
                        return out;
                    }
                    case "mandate" -> { return List.of("OFF", "ADVISOR", "STEWARD", "VICEROY"); }
                    case "mandatecap" -> { return List.of("ADVISOR", "STEWARD", "VICEROY"); }
                    case "store" -> { return List.of("material", "food", "plot"); }
                    default -> { }
                }
            }
        }
        return List.of();
    }
}
