package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.TownManager;
import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.Town;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.Consumer;

/**
 * The Towns panel (SPEC §36.5): the GUI door for /town — town list,
 * town detail (stores, plot, mayor, election, mandate, projects),
 * founding with an informed confirm, citizen reassignment. NPC-
 * faction towns render read-only (no manage buttons appear for a
 * viewer who cannot manage them). Title prefix is distinct from
 * NpcHub's so the two click handlers never clash.
 */
public final class TownHub implements Listener {
    private static final String T = "§8Argutus Towns";
    private final NpcManager manager;
    private final TownManager towns;
    private Consumer<Player> backToHub;
    private final Map<UUID, String> selectedTown = new HashMap<>();
    private final Map<UUID, Location> pendingFoundSite = new HashMap<>();

    public TownHub(NpcManager manager) { this.manager = manager; this.towns = manager.towns(); }

    public void setBackToHub(Consumer<Player> back) { this.backToHub = back; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static Inventory inv(String title, int size) { return Bukkit.createInventory(null, size, T + " · " + title); }

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    private static String loreId(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String l : it.getItemMeta().getLore()) if (l.startsWith(prefix)) return l.substring(prefix.length());
        return null;
    }

    // ------------------------------------------------------------ town list

    public void openTowns(Player p) {
        Inventory i = inv("Towns", 54);
        var f = factionOf(p);
        List<Town> list = new ArrayList<>();
        if (f != null) list.addAll(towns.townsOf(f.id()));
        else for (Town t : manager.town().towns) if (!t.dissolved) list.add(t); // factionless viewer: read-only world list
        int slot = 0;
        for (Town t : list) {
            if (slot >= 45) break;
            var tf = f != null && t.factionId.equals(f.id().toString()) ? f
                    : (manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null);
            i.setItem(slot++, item(t.capital ? Material.BEACON : Material.OAK_DOOR, "§e" + t.name,
                    "§7Faction: §f" + (tf != null ? tf.name() : "?") + (t.capital ? " §8(capital)" : ""),
                    "§7Tier: §f" + towns.townTier(t) + " §7· citizens §f" + towns.citizensOfTown(t).size(),
                    "§7Mayor: §f" + towns.mayorLine(t, tf),
                    "§aClick for the town detail",
                    "§8town:" + t.id));
        }
        if (slot == 0) i.setItem(22, item(Material.PAPER, "§7No towns yet", "§7A faction's capital appears here once it has citizens or a Director."));
        if (f != null && towns.isLeader(f, p.getUniqueId()))
            i.setItem(45, item(Material.WRITTEN_BOOK, "§eFound a town HERE",
                    "§7Stand on your faction's claimed land at the new center.",
                    "§7Charter: §f" + (long) manager.plugin().getConfig().getDouble("towns.charter-cost", 500) + " §7from the treasury.",
                    "§7Far sites need an exploration party (guards!) — the confirm shows it.",
                    "§7Name it with /town found <name>; the GUI uses a default name."));
        i.setItem(53, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ town detail

    public void openTown(Player p, Town t) {
        if (t == null) { openTowns(p); return; }
        selectedTown.put(p.getUniqueId(), t.id);
        var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        boolean mine = f != null && factionOf(p) != null && factionOf(p).id().equals(f.id());
        boolean leader = mine && towns.isLeader(f, p.getUniqueId());
        boolean manage = mine && towns.canManage(t, f, p.getUniqueId());
        var mode = towns.selectionMode(f);
        var store = towns.storeFor(t);
        Inventory i = inv("Town", 54);
        List<String> headLore = new ArrayList<>(List.of(
                "§7Tier: §f" + towns.townTier(t) + " §7· citizens §f" + towns.citizensOfTown(t).size()
                        + " §7· workers §f" + towns.recordsOfTown(t, NpcKind.WORKER).size(),
                "§7Mayor: §f" + towns.mayorLine(t, f),
                "§7Government: §f" + (f != null ? f.governmentId() : "?") + " §7→ seats by §f" + mode.name().toLowerCase(),
                "§7Director mandate: §f" + towns.directorFor(t).mandate + " §7(cap " + t.mandateCap + ")",
                "§7Faction AI: §f" + (t.aiEnabled ? "ON" : "OFF") + " §7(§44 — this town's switch; OFF = the Director decides nothing here)",
                "§7Center: §f" + (t.centerRef.isBlank() ? "unmarked" : t.centerRef)));
        // §41 (1.5.6): the faction's Roll of Honour rides the town detail (donors are faction-wide).
        if (f != null) {
            List<String> roll = manager.donorRollLines(f.id());
            if (!roll.isEmpty()) {
                headLore.add("§7Roll of Honour:");
                for (String line : roll.subList(0, Math.min(5, roll.size()))) headLore.add("§f" + line);
                if (roll.size() > 5) headLore.add("§7… and " + (roll.size() - 5) + " more");
            }
        }
        i.setItem(4, item(t.capital ? Material.BEACON : Material.OAK_DOOR, "§e" + t.name, headLore.toArray(new String[0])));
        // §45 (1.5.10): the Town Needs rollup — own-faction members, and admins viewing any town.
        if (mine || p.hasPermission("argutusnpcs.admin"))
            i.setItem(24, item(Material.PAPER, "§eTown needs",
                    "§7What " + t.name + " still needs — materials, food, money,",
                    "§7read from the same stores the Director uses. Read-only.",
                    "§aClick for the rollup"));
        if (manage) {
            i.setItem(10, item(Material.CHEST, "§eMaterial chest", "§7Look at a chest in this town and click"));
            i.setItem(12, item(Material.BREAD, "§eFood chest", "§7Look at a chest in this town and click"));
            i.setItem(14, item(Material.GRASS_BLOCK, "§eMark build plot here", "§7This town's projects start at your position"));
            i.setItem(28, item(Material.COMPASS, "§eTown Director mandate",
                    "§7Now: §f" + towns.directorFor(t).mandate + " §7· cap §f" + t.mandateCap,
                    "§7Click to raise one step (mayor up to the cap; leader sets the cap in /town)"));
            i.setItem(26, item(Material.LEVER, "§eFaction AI: " + (t.aiEnabled ? "ON" : "OFF"),
                    "§7This town's switch (§44) — OFF: the Director makes NO decisions for " + t.name,
                    "§7(no job assignments, no project starts, no founding from here;",
                    "§7for the capital: no growth hires, claims or companies either).",
                    "§7Citizens' wages, food and lives continue — that is not the Director.",
                    "§7Click to flip (leader or this town's mayor)"));
            i.setItem(30, item(Material.BRICKS, "§eApprove next project", "§7Start the next fully-stocked project from this town's plan"));
        }
        if (mine && !towns.playerTownId(f.id(), p.getUniqueId()).equals(t.id))
            i.setItem(16, item(Material.ENDER_PEARL, "§eJoin this town", "§7Your assignment: elections, candidacy and hiring follow it"));
        // Mayor seat management
        if (!t.capital && mode == TownMath.SelectionMode.APPOINTMENT && leader)
            i.setItem(20, item(Material.PLAYER_HEAD, "§eAppoint mayor…", "§7Pick from this town's players and senior citizens"));
        if (!t.capital && leader && !"NONE".equals(t.mayorKind) && mode == TownMath.SelectionMode.APPOINTMENT)
            i.setItem(22, item(Material.BARRIER, "§eDismiss mayor", "§7Appointment governments: dismissal is instant"));
        if (!t.capital && mode == TownMath.SelectionMode.ELECTION) {
            if (t.electionOpen) {
                i.setItem(20, item(Material.PAPER, "§eElection OPEN — closes day " + t.electionCloseDay,
                        "§7Cast your vote below. Citizens vote by satisfaction scoring."));
                int s = 36;
                for (String key : t.candidates) {
                    if (s >= 45) break;
                    i.setItem(s++, item(Material.NAME_TAG, "§eVote: " + towns.candidateName(key),
                            "§7Your current vote: §f" + towns.candidateName(t.votes.getOrDefault(p.getUniqueId().toString(), "")),
                            "§8cand:" + key));
                }
            } else {
                i.setItem(20, item(Material.PAPER, "§eElection: term ends day " + t.termEndDay,
                        "§7The window opens at the daily cycle when the term ends."));
            }
        }
        if (!t.capital && mode == TownMath.SelectionMode.NONE)
            i.setItem(20, item(Material.PAPER, "§7No mayor seat", "§7Anarchist towns have no rulers — the Director runs the town."));
        i.setItem(32, item(Material.VILLAGER_SPAWN_EGG, "§eCitizens of " + t.name, "§7Roster — click a citizen to move them to YOUR town"));
        if (leader && !t.capital)
            i.setItem(34, item(Material.TNT, "§eDissolve town…", "§7Citizens return to the capital. The charter is not refunded."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ §45 town needs (read-only rollup)

    /**
     * The Town Needs panel (SPEC §45): one screen per town — a row
     * per build project with its per-item shortfalls in lore, the
     * food reserve with the Director's open food contracts, and the
     * treasury against every queued obligation. It only REPORTS:
     * opening it changes nothing.
     */
    public void openNeeds(Player p, Town t) {
        if (t == null) { openTowns(p); return; }
        selectedTown.put(p.getUniqueId(), t.id);
        var report = manager.townNeedsReport(t);
        Inventory i = inv("Town Needs", 54);
        List<String> head = new ArrayList<>(List.of("§7Faction: §f" + report.factionName()));
        if (report.allMet()) {
            head.add("§aAll needs met — stocked, fed, and the treasury");
            head.add("§acovers every queued obligation.");
        } else {
            if (report.totalMissingUnits() > 0) head.add("§cMaterials missing: §f" + report.totalMissingUnits() + " unit(s)");
            if (report.food().dailyConsumption() > 0 && report.food().daysOfReserve() < 1) head.add("§cFood reserve: under one day");
            if (report.money().treasuryKnown() && report.money().headroom() < 0)
                head.add("§cTreasury shortfall: §f" + (long) -report.money().headroom());
        }
        i.setItem(4, item(t.capital ? Material.BEACON : Material.OAK_DOOR, "§e" + t.name + " — needs", head.toArray(new String[0])));

        // Materials: header + one row per project (active first, then the queued plan).
        i.setItem(9, item(Material.BRICKS, "§eMaterials"));
        int slot = 10;
        if (report.allProjects().isEmpty()) {
            i.setItem(slot++, item(Material.PAPER, "§7No projects queued or underway",
                    "§7The town plan has nothing on for " + t.name + "."));
        }
        int shown = 0;
        for (var proj : report.allProjects()) {
            if (slot > 25) break;
            shown++;
            List<String> lore = new ArrayList<>();
            if (proj.items().isEmpty()) lore.add("§7No materials required.");
            for (var need : proj.items()) {
                lore.add(need.met()
                        ? "§7" + need.item() + ": have §f" + need.have() + " §7/ need §f" + need.need()
                        : "§c" + need.item() + ": have §f" + need.have() + " §7/ need §f" + need.need() + " §c— missing " + need.missing());
            }
            if (proj.fullyStocked() && !proj.items().isEmpty()) lore.add("§aFully stocked");
            i.setItem(slot++, item("ACTIVE".equals(proj.state()) ? Material.BRICKS : Material.PAPER,
                    "§f" + proj.template().replace('_', ' ') + " §7(" + ("ACTIVE".equals(proj.state()) ? "underway" : "queued") + ")",
                    lore.toArray(new String[0])));
        }
        if (shown < report.allProjects().size() && slot <= 25)
            i.setItem(slot, item(Material.PAPER, "§7… and " + (report.allProjects().size() - shown) + " more",
                    "§7/town needs " + t.name + " lists them all."));

        // Food: one row carrying the whole section.
        var food = report.food();
        List<String> foodLore = new ArrayList<>();
        foodLore.add("§7In the food chest: §f" + food.stockUnits() + " §7edible units");
        if (food.dailyConsumption() <= 0) {
            foodLore.add("§7No mouths here — no daily drain.");
        } else {
            foodLore.add("§7Eaten daily: §f" + (long) food.dailyConsumption() + " §7units");
            foodLore.add(food.daysOfReserve() >= 1
                    ? "§7Reserve: §f" + food.daysOfReserve() + " §7day(s) §7(Director's target: "
                        + manager.plugin().getConfig().getInt("director.food-reserve-days", 5) + ")"
                    : "§cReserve: under one day — the chest runs dry today");
        }
        if (food.contracts().isEmpty()) foodLore.add("§7No food contracts outstanding.");
        for (var ct : food.contracts())
            foodLore.add("§7Contract: §f" + ct.item() + " §7× §f" + ct.remaining() + " §7still to deliver — pays §f" + (long) ct.reward());
        i.setItem(27, item(Material.BREAD, "§eFood", foodLore.toArray(new String[0])));

        // Money: one row carrying the whole section.
        var money = report.money();
        List<String> moneyLore = new ArrayList<>();
        moneyLore.add(money.treasuryKnown()
                ? "§7Faction treasury: §f" + (long) money.balance()
                : "§7Faction treasury: §funavailable (ArgutusFactions offline)");
        if (money.obligations().isEmpty()) moneyLore.add("§7Nothing queued against the treasury.");
        for (var ob : money.obligations())
            moneyLore.add("§7" + ob.label() + ": §f" + (long) ob.amount());
        if (!money.obligations().isEmpty())
            moneyLore.add("§7Total obligations: §f" + (long) money.totalObligations());
        if (money.treasuryKnown())
            moneyLore.add(money.headroom() >= 0
                    ? "§aHeadroom after obligations: §f" + (long) money.headroom()
                    : "§cShortfall: §f" + (long) -money.headroom() + " §c— the treasury cannot cover everything queued");
        i.setItem(29, item(Material.GOLD_INGOT, "§eMoney", moneyLore.toArray(new String[0])));

        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ candidates / citizens / confirm

    private void openCandidates(Player p, Town t) {
        var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        Inventory i = inv("Appoint Mayor", 54);
        int s = 0;
        if (f != null) {
            for (var e : manager.phase9().membersOf(f.id().toString())) {
                if (!towns.playerTownId(f.id(), uuidOf(e.player)).equals(t.id)) continue;
                String key = "P:" + e.player;
                if (s < 45) i.setItem(s++, item(Material.PLAYER_HEAD, "§e" + towns.candidateName(key), "§7Player of " + t.name, "§8cand:" + key));
            }
            for (NpcRecord r : towns.citizensOfTown(t)) {
                String key = "N:" + r.id();
                if (towns.validateCandidate(t, f, key) != null) continue;
                if (s < 45) i.setItem(s++, item(Material.VILLAGER_SPAWN_EGG, "§e" + r.name(),
                        "§7Citizen · level " + r.level() + " · age " + r.ageDays() + "d", "§8cand:" + key));
            }
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No eligible candidates", "§7Players must /town join first; citizens must live here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openCitizens(Player p, Town t) {
        Inventory i = inv("Citizens", 54);
        var f = factionOf(p);
        String myTown = f == null ? "" : towns.playerTownId(f.id(), p.getUniqueId());
        int s = 0;
        for (NpcRecord r : towns.recordsOfTown(t, null)) {
            if (s >= 45) break;
            boolean canMove = f != null && t.factionId.equals(f.id().toString())
                    && (towns.isLeader(f, p.getUniqueId()) || towns.isMayor(t, p.getUniqueId())) && !myTown.equals(t.id);
            i.setItem(s++, item(Material.VILLAGER_SPAWN_EGG, "§e" + r.name(),
                    "§7" + r.kind() + " " + r.role() + " · level " + r.level() + " · purse " + (long) r.purseBalance(),
                    canMove ? "§aClick: reassign to your town" : "§7Lives in " + t.name,
                    "§8npc:" + r.id()));
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No citizens here yet"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openFoundConfirm(Player p, Location site) {
        var f = factionOf(p);
        if (f == null) return;
        pendingFoundSite.put(p.getUniqueId(), site);
        Town origin = towns.townForHire(f, site); // nearest town sends the settlers
        boolean party = towns.siteNeedsParty(f, site);
        int guards = towns.guardsOfTown(origin).size();
        int minGuards = manager.plugin().getConfig().getInt("towns.exploration.min-guards", 2);
        Inventory i = inv("Confirm Founding", 27);
        i.setItem(4, item(Material.WRITTEN_BOOK, "§eFound a town here?",
                "§7Charter: §f" + (long) manager.plugin().getConfig().getDouble("towns.charter-cost", 500) + " §7from the faction treasury",
                "§7Settlers come from: §f" + origin.name,
                party ? "§cNon-contiguous site — an EXPLORATION PARTY is required"
                        : "§aContiguous site — the town is founded at once",
                party ? "§7Guards in " + origin.name + ": §f" + guards + " §7/ minimum §f" + minGuards
                        : "§7No party needed",
                party && guards < minGuards ? "§cNOT ENOUGH GUARDS — the dispatch will refuse" : "§7The party eats from " + origin.name + "'s food chest"));
        i.setItem(11, item(Material.EMERALD_BLOCK, "§aCONFIRM founding"));
        i.setItem(15, item(Material.BARRIER, "§cCancel"));
        p.openInventory(i);
    }

    private UUID uuidOf(String s) { try { return UUID.fromString(s); } catch (Exception e) { return new UUID(0, 0); } }

    // ------------------------------------------------------------ clicks

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String title = e.getView().getTitle();
        String name = clicked.getItemMeta().getDisplayName();
        Town selected = towns.townById(selectedTown.getOrDefault(p.getUniqueId(), ""));
        var f = factionOf(p);

        if (title.endsWith("Towns")) {
            if (name.equals("§7Back")) { if (backToHub != null) backToHub.accept(p); return; }
            String tid = loreId(clicked, "§8town:");
            if (tid != null) { openTown(p, towns.townById(tid)); return; }
            if (name.contains("Found a town HERE")) { openFoundConfirm(p, p.getLocation()); return; }
            return;
        }
        if (title.endsWith("Confirm Founding")) {
            Location site = pendingFoundSite.remove(p.getUniqueId());
            if (name.contains("CONFIRM") && f != null && site != null) {
                Town origin = towns.townForHire(f, site);
                String err = towns.dispatchFounding(f, origin, site, "", p.getName());
                p.sendMessage(err == null ? "§aDone — see /town list. (Name it properly next time with /town found <name>.)" : "§c" + err);
            }
            openTowns(p);
            return;
        }
        if (title.endsWith("Appoint Mayor")) {
            if (name.equals("§7Back")) { openTown(p, selected); return; }
            String key = loreId(clicked, "§8cand:");
            if (key != null && selected != null && f != null) {
                String err = towns.appointMayor(selected, f, key, p.getName());
                p.sendMessage(err == null ? "§a" + selected.mayorName + " is mayor of " + selected.name + "." : "§c" + err);
                openTown(p, selected);
            }
            return;
        }
        if (title.endsWith("Citizens")) {
            if (name.equals("§7Back")) { openTown(p, selected); return; }
            String nid = loreId(clicked, "§8npc:");
            if (nid != null && selected != null && f != null) {
                NpcRecord r = towns.recordById(nid);
                Town dest = towns.townById(towns.playerTownId(f.id(), p.getUniqueId()));
                if (r != null && dest != null && !dest.id.equals(selected.id)) {
                    towns.relocateToTown(r, dest);
                    manager.save();
                    p.sendMessage("§a" + r.name() + " reassigned to " + dest.name + ".");
                }
                openCitizens(p, selected);
            }
            return;
        }
        if (title.endsWith("Town Needs")) {
            if (name.equals("§7Back")) { openTown(p, selected); return; }
            return; // the rollup is read-only — every other click is a no-op
        }
        if (title.endsWith("Town")) {
            if (name.equals("§7Back")) { openTowns(p); return; }
            if (selected == null) return;
            if (name.contains("Town needs") && selected != null) { openNeeds(p, selected); return; }
            var tf = manager.factions().available() ? manager.factions().byId(UUID.fromString(selected.factionId)) : null;
            if (name.contains("Material chest") || name.contains("Food chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    towns.storeFor(selected).put(name.contains("Material") ? "material" : "food", BuildEngine.locRef(target.getLocation()));
                    manager.save();
                    p.sendMessage("§aDesignated for " + selected.name + ".");
                } else p.sendMessage("§cLook at a chest first.");
                openTown(p, selected); return;
            }
            if (name.contains("Mark build plot")) {
                towns.storeFor(selected).put("plot", BuildEngine.locRef(p.getLocation()));
                manager.save();
                p.sendMessage("§aBuild plot marked for " + selected.name + ".");
                openTown(p, selected); return;
            }
            if (name.contains("Join this town") && tf != null) {
                towns.setPlayerTown(tf.id(), p.getUniqueId(), selected);
                manager.save();
                p.sendMessage("§aYou now live in " + selected.name + ".");
                openTown(p, selected); return;
            }
            if (name.contains("Appoint mayor")) { openCandidates(p, selected); return; }
            if (name.contains("Dismiss mayor") && tf != null) {
                String err = towns.dismissMayor(selected, tf, p.getName());
                p.sendMessage(err == null ? "§aSeat vacated." : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.startsWith("§eVote: ") && tf != null) {
                String key = loreId(clicked, "§8cand:");
                String err = key == null ? "No such candidate." : towns.castVote(selected, tf, p, key);
                p.sendMessage(err == null ? "§aVote cast for " + towns.candidateName(key) + "." : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Town Director mandate") && tf != null) {
                var cur = towns.directorFor(selected).mandate;
                var levels = com.argutus.npcs.logic.FactionDirectorMath.Mandate.values();
                var next = levels[(cur.ordinal() + 1) % levels.length];
                String err = towns.setTownMandate(selected, next.name());
                p.sendMessage(err == null ? "§a" + selected.name + "'s Director mandate: " + next + "." : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Faction AI:") && tf != null) {
                String err = towns.setTownAi(selected, !selected.aiEnabled, p.getName());
                p.sendMessage(err == null ? "§aFaction AI for " + selected.name + ": " + (selected.aiEnabled ? "ON" : "OFF")
                        + " — the Director " + (selected.aiEnabled ? "resumes deciding for this town under its mandate." : "makes no decisions for this town; citizens' lives continue.") : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Approve next project") && tf != null) {
                String err = towns.startNextProject(selected, tf);
                p.sendMessage(err == null ? "§aProject started in " + selected.name + "." : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Citizens of")) { openCitizens(p, selected); return; }
            if (name.contains("Dissolve town") && tf != null) {
                p.sendMessage("§eDissolving is two-step in text: /town dissolve " + selected.name + " — then again to confirm.");
                p.closeInventory(); return;
            }
            return;
        }
    }
}
