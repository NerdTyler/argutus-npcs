package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.TownManager;
import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.logic.TownNameMath;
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
    private final Map<UUID, String> pendingFoundName = new HashMap<>(); // §67 (V-31): the §48-judged founding name awaiting confirm
    private final Map<UUID, String> dissolveArm = new HashMap<>(); // §67 (V-36): two-click dissolve arm (town id)
    private final Map<UUID, String> upgradeArm = new HashMap<>(); // §68 (1.5.34): two-click apartment-upgrade arm (town id)
    private final Map<UUID, String> renameArm = new HashMap<>(); // §67 (V-32): "<townId>:<newName>" awaiting the confirming click
    private final Map<UUID, String> annexArm = new HashMap<>(); // §67 (V-33): two-click annex arm (town id)
    private final Map<UUID, String> questArm = new HashMap<>(); // §M (1.5.36, N-1): two-click quest commission arm (family code)
    private final Map<UUID, String> moveCitizen = new HashMap<>(); // §67 (V-37): record id being reassigned
    private final Map<UUID, String> selectedVillage = new HashMap<>(); // §67 (V-34)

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

    // Pre-deploy fix wave (1.5.27, PD-4): panel paging on the Gazette pattern — no silent caps.
    private final Map<UUID, Map<String, Integer>> panelPages = new HashMap<>();

    private int pageOf(Player p, String key) {
        return panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).getOrDefault(key, 0);
    }

    private int paginate(Inventory i, Player p, String key, int total, int perPage, int prevSlot, int nextSlot) {
        int pages = com.argutus.npcs.logic.GuiSteps.pageCount(total, perPage);
        int page = com.argutus.npcs.logic.GuiSteps.clampPage(pageOf(p, key), total, perPage);
        if (pages > 1) {
            if (page > 0) i.setItem(prevSlot, item(Material.ARROW, "§ePrev page", "§8pg:" + key + ":prev", "§7Page " + (page + 1) + " of " + pages));
            if (page < pages - 1) i.setItem(nextSlot, item(Material.ARROW, "§eNext page", "§8pg:" + key + ":next", "§7Page " + (page + 1) + " of " + pages));
        }
        return page;
    }

    private void reopenPage(Player p, String key) {
        if (key.equals("towns")) { openTowns(p); return; }
        if (key.equals("annex")) { openAnnex(p); return; }
        if (key.equals("villages")) { openVillages(p); return; }
        Town t = towns.townById(selectedTown.getOrDefault(p.getUniqueId(), ""));
        if (t == null) { openTowns(p); return; }
        if (key.startsWith("vote:")) openTown(p, t);
        else if (key.startsWith("candidates:")) openCandidates(p, t);
        else if (key.startsWith("citizens:")) openCitizens(p, t);
        else openTowns(p);
    }

    // ------------------------------------------------------------ town list

    public void openTowns(Player p) {
        Inventory i = inv("Towns", 54);
        var f = factionOf(p);
        List<Town> list = new ArrayList<>();
        if (f != null) list.addAll(towns.townsOf(f.id()));
        else for (Town t : manager.town().towns) if (!t.dissolved) list.add(t); // factionless viewer: read-only world list
        // 1.5.27 (PD-4): the town list pages at 36/page (45–47 are panel buttons; arrows at 36/37).
        int page = paginate(i, p, "towns", list.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 36, list.size()); idx++) {
            Town t = list.get(idx);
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
                    "§7You will be asked for its name in chat (§48: required, unique server-wide)."));
        // §67 (1.5.25, V-33): annexation gets its GUI door.
        if (f != null && towns.isLeader(f, p.getUniqueId()))
            i.setItem(46, item(Material.WHITE_BANNER, "§eAnnex a town…",
                    "§7Foreign towns and free villages — gates judged fresh, two-click confirm (§49)"));
        // §67 (1.5.25, V-34): the free-village briefings get their GUI door.
        i.setItem(47, item(Material.VILLAGER_SPAWN_EGG, "§eFree villages…",
                "§7Briefings: stock, census, culture, church, leaning (§64) — and the give doors"));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): Back takes the standard slot 49 (was 53).
        i.setItem(49, item(Material.ARROW, "§7Back"));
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
                "§7Mayor: §f" + towns.mayorLine(t, f)));
        // §68 (1.5.34, §3): the seat readout rides beside the mayor line —
        // the same NpcManager.seatLine /town info prints.
        String seatLine = manager.seatLine(t, f);
        if (seatLine != null) headLore.add("§7" + seatLine);
        headLore.addAll(List.of(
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
            // §71 (1.5.34): the COMPANY roll beside it — one provider (companyDonorRollLines), both legs.
            List<String> companyRoll = manager.companyDonorRollLines(f.id());
            if (!companyRoll.isEmpty()) {
                headLore.add("§7Company Roll of Honour:");
                for (String line : companyRoll.subList(0, Math.min(5, companyRoll.size()))) headLore.add("§f" + line);
                if (companyRoll.size() > 5) headLore.add("§7… and " + (companyRoll.size() - 5) + " more");
            }
            // §72 (1.5.34): the merged Contributions reading under the rolls — one provider
            // (contributionRollLines), both legs: players and companies in one value ordering.
            List<String> contributions = manager.contributionRollLines(f.id());
            if (!contributions.isEmpty()) {
                headLore.add("§7Contributions:");
                for (String line : contributions.subList(0, Math.min(5, contributions.size()))) headLore.add("§f" + line);
                if (contributions.size() > 5) headLore.add("§7… and " + (contributions.size() - 5) + " more");
            }
        }
        // §72 (1.5.34): the personal Donate door beside the Roll it feeds — the GUI leg of
        // /town donate; the amount is asked in chat and judged by the one manager path.
        if (f != null && !t.village)
            i.setItem(48, item(Material.GOLD_INGOT, "§eDonate…",
                    "§7Give your own coin to " + t.name + " (§72) — it books",
                    "§7into your contributor standing at full face value.",
                    "§7Deliberately not /donate: that verb gives COMPANY coin (§71)."));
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
            // §68 (1.5.34, A4b + §3 parity): the in-place house→apartment
            // upgrade — the text leg is /town upgradeapartment; both legs
            // print SeatMath.UPGRADE_WARNING and confirm in two steps
            // before the one manager call (NpcManager.upgradeToApartment).
            boolean upgradeArmed = t.id.equals(upgradeArm.get(p.getUniqueId()));
            i.setItem(18, item(Material.BRICKS, upgradeArmed
                    ? "§cUpgrade to apartment block — click again to CONFIRM"
                    : "§eUpgrade to apartment block",
                    "§7Upgrade a completed house plot in place (§68).",
                    "§7" + com.argutus.npcs.logic.SeatMath.UPGRADE_WARNING,
                    upgradeArmed ? "§cThe second click starts the build." : "§eClick once to arm — the warning above is the deal."));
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
                // 1.5.27 (PD-4): the candidate strip pages — /town vote takes any
                // candidate name, so every candidate must be reachable here too.
                int vpage = paginate(i, p, "vote:" + t.id, t.candidates.size(), 9, 45, 46);
                int s = 36;
                for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(vpage, 9); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(vpage, 9, t.candidates.size()); idx++) {
                    String key = t.candidates.get(idx);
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
        i.setItem(32, item(Material.VILLAGER_SPAWN_EGG, "§eCitizens of " + t.name, "§7Roster — click a citizen to pick a destination town"));
        // §67 (1.5.25, V-32/V-36/V-38): rename, two-click dissolve, mandate cap — the town detail is complete.
        if (leader) {
            String armedRename = renameArm.get(p.getUniqueId());
            boolean renameArmed = armedRename != null && armedRename.startsWith(t.id + ":");
            i.setItem(33, item(Material.NAME_TAG,
                    renameArmed ? "§cRename to '" + armedRename.substring(t.id.length() + 1) + "' — click to CONFIRM" : "§eRename town…",
                    "§7The new name is §48-judged in chat first; this button executes it"));
        }
        if (leader && !t.capital) {
            boolean armed = t.id.equals(dissolveArm.get(p.getUniqueId()));
            i.setItem(34, item(Material.TNT, armed ? "§cDissolve " + t.name + " — click again to CONFIRM" : "§eDissolve town…",
                    "§7Citizens return to the capital. The charter is not refunded."));
        }
        if (leader)
            i.setItem(35, item(Material.COMPASS, "§eMandate cap: " + t.mandateCap,
                    "§7Click to cycle ADVISOR → STEWARD → VICEROY (a mayor raises the mandate up to the cap)"));
        // §M/IA-2 (1.5.36, N-1): the Quest panel door — town scope, in the hub flow.
        if (mine) i.setItem(38, item(Material.WRITTEN_BOOK, "§eQuests — issue commission",
                "§7Commission adventurers in " + (f != null ? f.name() : "the faction") + "'s name (§M/IA-2).",
                "§7Leader only to post; anyone may look. Text leg: /town quest"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ §M quest panel (1.5.36, N-1)

    /** The Quest panel: families + town state (NpcManager.questPanelLines is the text leg's provider), leader two-click posting at the config default reward. */
    public void openQuests(Player p, Town t) {
        if (t == null) { openTowns(p); return; }
        selectedTown.put(p.getUniqueId(), t.id);
        var f = manager.factions().available() ? manager.factions().byId(java.util.UUID.fromString(t.factionId)) : null;
        boolean leader = f != null && towns.isLeader(f, p.getUniqueId());
        Inventory i = inv("Quests", 54);
        i.setItem(4, item(Material.WRITTEN_BOOK, "§eIssue commission — by decree of " + (f != null ? f.name() : "?"),
                "§7Quests for " + t.name + ", escrowed from the town treasury.",
                "§7Rewards here are the config defaults; /town quest post <family> <reward> names any amount inside the module caps."));
        int slot = 10;
        for (String code : List.of("C1", "C2", "C3", "C4")) {
            var fam = com.argutus.npcs.logic.QuestNeedsMath.Family.byCode(code);
            boolean armed = code.equals(questArm.get(p.getUniqueId()));
            i.setItem(slot++, item(Material.PAPER, armed ? "§cPost " + code + " — click again to CONFIRM" : "§e" + code + " " + fam.label(),
                    "§7" + code + " — " + fam.label() + " (§M/IA-2)",
                    leader ? (armed ? "§cThe second click posts it, escrow from the treasury." : "§eClick once to arm.")
                            : "§7Leader only — commissions issue in the faction leader's name.",
                    "§8quest:" + code));
        }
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
        head.add("§7Visitors drawn so far: §f" + manager.tourism().visitorCount(t) + " §7(§63 tourism)");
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
            // §70 (1.5.34): held entries are named — the same BuildMath.heldLine strings /town needs prints.
            for (String heldLine : proj.heldLines()) lore.add("§e" + heldLine);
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

        // Care (§66, 1.5.24): healing capacity + the tavern — the same facts /town needs prints.
        var care = report.care();
        List<String> careLore = new ArrayList<>();
        if (care.hospitalBeds() > 0) {
            careLore.add("§7Hospital: §f" + care.hospitalBeds() + " §7bed(s), §f" + care.hospitalBedsFree() + " §7free"
                    + (care.healerStaffed() ? " §7· §ahealer on staff" : " §7· §cno healer — unstaffed care only"));
        } else {
            careLore.add("§7Hospital: §fnone standing §7— citizens heal at home, slowly (the settled law)");
        }
        careLore.add(care.templePath()
                ? "§7Temple door: §aopen §7(a priest tends the faithful here)"
                : "§7Temple door: §fclosed §7(no temple with a priest in residence)");
        careLore.add(care.injuredCitizens() > 0
                ? "§cAbed now: §f" + care.injuredCitizens() + " §ccitizen(s) recovering"
                : "§7Abed now: §fnone §7— nobody is injured");
        if (care.tavernPresent()) {
            careLore.add("§7Tavern: " + (care.tavernOpen() ? "§aopen" : "§cclosed today")
                    + " §7· operator " + (care.tavernOperator().isBlank() ? "TOWN" : care.tavernOperator())
                    + " §7— spend, tourism and arrivals run faster through it");
        } else {
            careLore.add("§7Tavern: §fnone standing");
        }
        i.setItem(31, item(Material.SPLASH_POTION, "§eCare & Tavern", careLore.toArray(new String[0])));

        // Lodging (§69, 1.5.34): hotel + B&Bs + tonight's occupancy — the
        // same NeedsMath.LodgingNeed record /town needs prints. Reported,
        // never gated: the panel's allMet verdict ignores it.
        var lodging = report.lodging();
        List<String> lodgingLore = new ArrayList<>();
        if (lodging.hotelStanding()) {
            lodgingLore.add("§7Hotel: §fstanding §7· §f" + lodging.hotelRooms() + " §7guest room(s) · operator "
                    + (lodging.hotelOperator().isBlank() ? "TOWN" : lodging.hotelOperator()));
        } else {
            lodgingLore.add("§7Hotel: §fnone standing §7— visitors lodge at B&Bs or sleep informal");
        }
        if (lodging.bnbCount() > 0) {
            lodgingLore.add("§7B&Bs: §f" + lodging.bnbOpen() + "§7/§f" + lodging.bnbCount() + " §7open tonight"
                    + (lodging.bnbKeepers().isEmpty() ? "" : " §7· kept by " + String.join(", ", lodging.bnbKeepers())));
        } else {
            lodgingLore.add("§7B&Bs: §fnone §7— no householder lets spare rooms here");
        }
        lodgingLore.add("§7Tonight: §f" + lodging.lodgedTonight() + "§7/§f" + lodging.capacity() + " §7room(s) held");
        lodgingLore.add("§7Guest-nights so far: §f" + lodging.guestNights());
        i.setItem(33, item(Material.RED_BED, "§eLodging", lodgingLore.toArray(new String[0])));

        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ candidates / citizens / confirm

    private void openCandidates(Player p, Town t) {
        var f = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        Inventory i = inv("Appoint Mayor", 54);
        // 1.5.27 (PD-4): players + citizens are one candidate sequence — it pages as one list.
        List<ItemStack> cands = new ArrayList<>();
        if (f != null) {
            for (var e : manager.phase9().membersOf(f.id().toString())) {
                if (!towns.playerTownId(f.id(), uuidOf(e.player)).equals(t.id)) continue;
                String key = "P:" + e.player;
                cands.add(item(Material.PLAYER_HEAD, "§e" + towns.candidateName(key), "§7Player of " + t.name, "§8cand:" + key));
            }
            for (NpcRecord r : towns.citizensOfTown(t)) {
                String key = "N:" + r.id();
                if (towns.validateCandidate(t, f, key) != null) continue;
                cands.add(item(Material.VILLAGER_SPAWN_EGG, "§e" + r.name(),
                        "§7Citizen · level " + r.level() + " · age " + r.ageDays() + "d", "§8cand:" + key));
            }
        }
        int page = paginate(i, p, "candidates:" + t.id, cands.size(), 45, 45, 46);
        int s = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, cands.size()); idx++)
            i.setItem(s++, cands.get(idx));
        if (cands.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No eligible candidates", "§7Players must /town join first; citizens must live here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openCitizens(Player p, Town t) {
        Inventory i = inv("Citizens", 54);
        var f = factionOf(p);
        // 1.5.27 (PD-4): the town roster pages.
        var records = towns.recordsOfTown(t, null);
        int page = paginate(i, p, "citizens:" + t.id, records.size(), 45, 45, 46);
        int s = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, records.size()); idx++) {
            NpcRecord r = records.get(idx);
            // §67 (1.5.25, V-37): movability judged against the TEXT gate — leader, or
            // mayor of the source OR the destination town (any own-faction destination).
            // §67 addendum 5 (1.5.30, S-4): one helper judges it for render AND click.
            boolean canMove = canMoveFrom(p, t, f);
            i.setItem(s++, item(Material.VILLAGER_SPAWN_EGG, "§e" + r.name(),
                    "§7" + r.kind() + " " + r.role() + " · level " + r.level() + " · purse " + (long) r.purseBalance(),
                    canMove ? "§aClick: choose a destination town" : "§7Lives in " + t.name,
                    "§8npc:" + r.id()));
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No citizens here yet"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 addendum 5 (1.5.30, GUI-flow S-4): can this viewer move anyone out of
     *  town {@code t}? The render's promise and the click's gate are one judgement. */
    private boolean canMoveFrom(Player p, Town t, com.argutus.npcs.hook.FactionsHook.FactionInfo f) {
        if (f == null || !t.factionId.equals(f.id().toString())) return false;
        boolean leaderOrSrcMayor = towns.isLeader(f, p.getUniqueId()) || towns.isMayor(t, p.getUniqueId());
        for (Town dest : towns.townsOf(f.id())) {
            if (dest.id.equals(t.id)) continue;
            if (leaderOrSrcMayor || towns.isMayor(dest, p.getUniqueId())) return true;
        }
        return false;
    }

    /** §67 (V-37): the destination picker — every own-faction town, gated per town by the text rule. */
    private void openMoveCitizen(Player p, Town src, NpcRecord r) {
        moveCitizen.put(p.getUniqueId(), r.id().toString());
        selectedTown.put(p.getUniqueId(), src.id);
        Inventory i = inv("Move Citizen", 54);
        var f = factionOf(p);
        int s = 0;
        if (f != null) {
            boolean leaderOrSrcMayor = towns.isLeader(f, p.getUniqueId()) || towns.isMayor(src, p.getUniqueId());
            for (Town dest : towns.townsOf(f.id())) {
                if (dest.id.equals(src.id)) continue;
                boolean allowed = leaderOrSrcMayor || towns.isMayor(dest, p.getUniqueId());
                i.setItem(s++, item(Material.OAK_DOOR, "§e" + dest.name,
                        allowed ? "§aClick: move " + r.name() + " here" : "§7You are neither leader nor a mayor of either town",
                        "§8dest:" + dest.id));
            }
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No other towns to move to"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private String factionNameOf(Town t) {
        if (t.factionId == null || t.factionId.isBlank()) return "free village";
        var tf = manager.factions().available() ? manager.factions().byId(UUID.fromString(t.factionId)) : null;
        return tf != null ? tf.name() : t.factionId;
    }

    private String factionNameById(String id) {
        if (id == null || id.isBlank()) return "?";
        var tf = manager.factions().available() ? manager.factions().byId(UUID.fromString(id)) : null;
        return tf != null ? tf.name() : "?";
    }

    /** §67 (V-33): the annexation panel — every foreign town/village, gates fresh, two-click confirm. */
    private void openAnnex(Player p) {
        Inventory i = inv("Annex", 54);
        var f = factionOf(p);
        // 1.5.27 (PD-4): the annex picker pages over every foreign town/village.
        List<Town> foreign = new ArrayList<>();
        for (Town t : manager.town().towns) {
            if (t.dissolved) continue;
            if (f != null && t.factionId.equals(f.id().toString())) continue;
            foreign.add(t);
        }
        int page = paginate(i, p, "annex", foreign.size(), 45, 45, 46);
        int s = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, foreign.size()); idx++) {
            Town t = foreign.get(idx);
            String err = towns.annexError(t, f);
            boolean armed = t.id.equals(annexArm.get(p.getUniqueId()));
            List<String> lore = new ArrayList<>();
            lore.add("§7Held by: §f" + factionNameOf(t));
            if (t.village) lore.add(manager.villages().consentFor(t, f)
                    ? "§aLeans your way — annexes as a UNION (no unrest)"
                    : "§cDoes not lean your way — annexing is SEIZURE (unrest)");
            lore.add(err != null ? "§c" + err : armed ? "§cClick again to CONFIRM the annexation" : "§aClick to arm, click again to confirm");
            lore.add("§8annex:" + t.id);
            i.setItem(s++, item(t.capital ? Material.BEACON : Material.OAK_DOOR, "§e" + t.name, lore.toArray(new String[0])));
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No foreign towns to annex"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-34): the village list — every village-scope town. */
    private void openVillages(Player p) {
        Inventory i = inv("Villages", 54);
        // 1.5.27 (PD-4): the village list pages.
        List<Town> villages = new ArrayList<>();
        for (Town t : manager.town().towns) if (!t.dissolved && manager.villages().villageScope(t)) villages.add(t);
        int page = paginate(i, p, "villages", villages.size(), 45, 45, 46);
        int s = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 45); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 45, villages.size()); idx++) {
            Town t = villages.get(idx);
            i.setItem(s++, item(Material.VILLAGER_SPAWN_EGG, "§e" + t.name,
                    t.village ? "§7Free village · beds " + t.villageBeds + " · purse " + (long) t.villagePurse
                            : "§7Began as a village — now held by " + factionNameOf(t),
                    "§aClick for the briefing",
                    "§8village:" + t.id));
        }
        if (s == 0) i.setItem(22, item(Material.PAPER, "§7No villages on the map"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** §67 (V-34/V-35): the village briefing — the same data /town village prints, plus the give doors. */
    private void openVillage(Player p, Town t) {
        selectedVillage.put(p.getUniqueId(), t.id);
        selectedTown.put(p.getUniqueId(), t.id);
        var v = manager.villages();
        var viewer = factionOf(p);
        Inventory i = inv("Village", 54);
        List<String> lore = new ArrayList<>();
        if (t.village) {
            lore.add("§7Free village (no faction)");
            lore.add("§7Beds §f" + t.villageBeds + " §7· houses §f" + t.villageHouses + " §7· purse §f" + (long) t.villagePurse + " §7· food store §f" + (long) t.villageFood);
            if (!t.villageCensus.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                t.villageCensus.forEach((k, n) -> { if (n > 0) sb.append(k).append(' ').append(n).append(" · "); });
                if (!sb.isEmpty()) lore.add("§7Standing: §f" + sb.toString().trim());
            }
        } else {
            lore.add("§7A town that began as a village, now held by " + factionNameOf(t));
            lore.add("§7Standing beds: §f" + t.villageBeds + " §7· houses: §f" + t.villageHouses);
        }
        lore.add(t.culture.isBlank() ? "§7Culture: §fblank — it copies the ways of whoever holds or neighbours it"
                : "§7Culture: §f" + t.culture + " §7(copied — villages relay culture, they never mint it)");
        lore.add("§7Church: §f" + v.churchHolderFactionLine(t));
        if (v.unrestActive(t)) lore.add("§cUnder seizure unrest — no welcome here yet.");
        if (!t.forceHolder.isBlank()) lore.add("§7Held by force: §f" + factionNameById(t.forceHolder) + " §7(" + t.forceDays + " day(s) holding)");
        for (String line : v.leaningLines(t, viewer)) lore.add("§7" + line);
        i.setItem(4, item(Material.VILLAGER_SPAWN_EGG, "§e" + t.name, lore.toArray(new String[0])));
        if (t.village) {
            // §67 addendum 5 (1.5.30, GUI-flow S-9): gated doors are HIDDEN, not
            // rendered-then-refused — money gifts need the viewer's own leadership,
            // food gifts need a faction at all (Town Detail's hide-gated pattern).
            boolean leaderViewer = viewer != null && towns.isLeader(viewer, p.getUniqueId());
            if (leaderViewer) {
                i.setItem(10, item(Material.GOLD_INGOT, "§eGive 100", "§7Treasury gift — the MONEY courtship vector (leader)"));
                i.setItem(12, item(Material.GOLD_INGOT, "§eGive 500", "§7Treasury gift — the MONEY courtship vector (leader)"));
                i.setItem(14, item(Material.GOLD_INGOT, "§eGive 1000", "§7Treasury gift — the MONEY courtship vector (leader)"));
                // §67 addendum 3 (1.5.28, FA-7c): the text leg's free amount (/town give
                // <village> <amount>) as a chat prompt — the fixed steps stay for speed.
                i.setItem(15, item(Material.GOLD_INGOT, "§eGive custom…", "§7Type any amount in chat — the MONEY courtship vector (leader)"));
            }
            if (viewer != null)
                i.setItem(16, item(Material.BREAD, "§eGive food (main hand)", "§7Deliver the edible stack in your main hand — the FOOD vector"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openFoundConfirm(Player p, Location site, String townName) {
        var f = factionOf(p);
        if (f == null) return;
        pendingFoundSite.put(p.getUniqueId(), site);
        Town origin = towns.townForHire(f, site); // nearest town sends the settlers
        boolean party = towns.siteNeedsParty(f, site);
        int guards = towns.guardsOfTown(origin).size();
        int minGuards = manager.plugin().getConfig().getInt("towns.exploration.min-guards", 2);
        Inventory i = inv("Confirm Founding", 27);
        i.setItem(4, item(Material.WRITTEN_BOOK, "§eFound '" + townName + "' here?",
                "§7Name: §f" + townName + " §7(§48-judged)",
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

        // 1.5.27 (PD-4): page navigation — the lore carries panel key + direction.
        String pg = loreId(clicked, "§8pg:");
        if (pg != null) {
            int cut = pg.lastIndexOf(':');
            String key = pg.substring(0, cut);
            int delta = pg.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            reopenPage(p, key);
            return;
        }
        if (title.endsWith("Towns")) {
            if (name.equals("§7Back")) { if (backToHub != null) backToHub.accept(p); return; }
            String tid = loreId(clicked, "§8town:");
            if (tid != null) { openTown(p, towns.townById(tid)); return; }
            // §67 (1.5.25, V-31): founding asks for the name in chat and judges it with the
            // SAME §48 rule the text door uses — the old default-name bypass is closed.
            if (name.contains("Found a town HERE")) {
                Location at = p.getLocation();
                ChatPrompt.ask(p, "§eName the new town (§48: required, unique server-wide):", typed -> {
                    String norm = TownNameMath.normalize(typed);
                    String err = towns.townNameError(norm, null);
                    if (err != null) { p.sendMessage("§c" + err); openTowns(p); return; }
                    pendingFoundName.put(p.getUniqueId(), norm);
                    openFoundConfirm(p, at, norm);
                }, () -> openTowns(p));
                return;
            }
            if (name.contains("Annex a town")) { openAnnex(p); return; }
            if (name.contains("Free villages")) { openVillages(p); return; }
            return;
        }
        if (title.endsWith("Confirm Founding")) {
            Location site = pendingFoundSite.remove(p.getUniqueId());
            String townName = pendingFoundName.remove(p.getUniqueId());
            if (name.contains("CONFIRM") && f != null && site != null) {
                if (townName == null) { p.sendMessage("§cThe founding name was lost — start again."); openTowns(p); return; }
                // §67 (V-31): re-judged at execution, exactly as the text door judges it.
                String nameErr = towns.townNameError(townName, null);
                if (nameErr != null) { p.sendMessage("§c" + nameErr); openTowns(p); return; }
                Town origin = towns.townForHire(f, site);
                String err = towns.dispatchFounding(f, origin, site, townName, p.getName());
                p.sendMessage(err == null ? "§aDone — see /town list." : "§c" + err);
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
                if (r != null) {
                    // §67 addendum 5 (1.5.30, GUI-flow S-4): an unmovable citizen's
                    // click explains itself instead of opening a picker whose every
                    // destination would refuse.
                    if (!canMoveFrom(p, selected, f)) {
                        p.sendMessage("§7You can't reassign " + r.name() + " — only the leader or a mayor of either town can.");
                        return;
                    }
                    openMoveCitizen(p, selected, r);
                }
            }
            return;
        }
        if (title.endsWith("Move Citizen")) {
            // §67 addendum 5 (1.5.30, GUI-flow S-4): Back returns to the roster you
            // came from, not the town detail.
            if (name.equals("§7Back")) { openCitizens(p, selected); return; }
            String did = loreId(clicked, "§8dest:");
            String nid = moveCitizen.get(p.getUniqueId());
            if (did != null && nid != null && selected != null && f != null) {
                NpcRecord r = towns.recordById(nid);
                Town dest = towns.townById(did);
                if (r != null && dest != null) {
                    // §67 (V-37): the TEXT gate — leader, or mayor of either town.
                    if (towns.isLeader(f, p.getUniqueId()) || towns.isMayor(selected, p.getUniqueId()) || towns.isMayor(dest, p.getUniqueId())) {
                        towns.relocateToTown(r, dest);
                        manager.save();
                        p.sendMessage("§a" + r.name() + " reassigned to " + dest.name + ".");
                    } else p.sendMessage("§cOnly the leader or a mayor of either town reassigns citizens.");
                }
                openCitizens(p, selected);
            }
            return;
        }
        if (title.endsWith("Annex")) {
            if (name.equals("§7Back")) { openTowns(p); return; }
            String aid = loreId(clicked, "§8annex:");
            if (aid != null && f != null) {
                Town t = towns.townById(aid);
                if (t != null) {
                    String err = towns.annexError(t, f);
                    if (err != null) { p.sendMessage("§c" + err); openAnnex(p); return; }
                    if (!aid.equals(annexArm.get(p.getUniqueId()))) {
                        annexArm.put(p.getUniqueId(), aid);
                        p.sendMessage("§eAnnex " + t.name + "? Click it again to confirm.");
                        openAnnex(p);
                        return;
                    }
                    annexArm.remove(p.getUniqueId());
                    String done = towns.annexTown(t, f, p.getName());
                    p.sendMessage(done == null ? "§a" + t.name + " is yours. (Rename it from its town detail, if you like.)" : "§c" + done);
                }
                openTowns(p);
            }
            return;
        }
        if (title.endsWith("Villages")) {
            if (name.equals("§7Back")) { openTowns(p); return; }
            String vid = loreId(clicked, "§8village:");
            if (vid != null) { Town t = towns.townById(vid); if (t != null) { openVillage(p, t); return; } }
            return;
        }
        if (title.endsWith("Village")) {
            if (name.equals("§7Back")) { openVillages(p); return; }
            Town t = towns.townById(selectedVillage.getOrDefault(p.getUniqueId(), ""));
            if (t == null) return;
            if (name.contains("Give custom")) {
                // §67 addendum 3 (1.5.28, FA-7c): free amount via the house chat
                // capture — the same giveMoney call the fixed steps execute.
                ChatPrompt.ask(p, "§eGift amount for " + t.name + " (treasury):", text -> {
                    try {
                        double amt = Double.parseDouble(text.trim());
                        String err = manager.villages().giveMoney(p, t, amt);
                        p.sendMessage(err == null ? "§aGiven. " + t.name + " remembers generosity." : "§c" + err);
                    } catch (NumberFormatException ex) { p.sendMessage("§cAmount must be a number."); }
                    openVillage(p, t);
                }, () -> openVillage(p, t));
            } else if (name.contains("Give 100") || name.contains("Give 500") || name.contains("Give 1000")) {
                double amt = name.contains("1000") ? 1000 : name.contains("500") ? 500 : 100;
                String err = manager.villages().giveMoney(p, t, amt);
                p.sendMessage(err == null ? "§aGiven. " + t.name + " remembers generosity." : "§c" + err);
                openVillage(p, t);
            } else if (name.contains("Give food")) {
                String err = manager.villages().giveFood(p, t, Integer.MAX_VALUE);
                p.sendMessage(err == null ? "§aDelivered. Sustained generosity is what a village remembers." : "§c" + err);
                openVillage(p, t);
            }
            return;
        }
        if (title.endsWith("Quests")) {
            if (name.contains("Back")) { Town bt = towns.townById(selectedTown.getOrDefault(p.getUniqueId(), "")); if (bt != null) openTown(p, bt); else openTowns(p); return; }
            String code = loreId(clicked, "§8quest:");
            if (code != null) {
                if (!code.equals(questArm.get(p.getUniqueId()))) {
                    questArm.put(p.getUniqueId(), code);
                    p.sendMessage("§eCommission " + code + " armed — click it again to issue it in your faction's name.");
                } else {
                    questArm.remove(p.getUniqueId());
                    var fam = com.argutus.npcs.logic.QuestNeedsMath.Family.byCode(code);
                    double reward = manager.plugin().getConfig().getDouble("quests.reward-" + code.toLowerCase(), 100);
                    String err = manager.postManualQuest(p, code, reward);
                    p.sendMessage(err == null ? "§aCommission issued — by decree of your faction: Quest " + code + " posted to the board." : "§c" + err);
                }
                Town qt = towns.townById(selectedTown.getOrDefault(p.getUniqueId(), ""));
                if (qt != null) openQuests(p, qt);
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
            if (name.contains("Quests — issue commission") && selected != null) { openQuests(p, selected); return; }
            // §72 (1.5.34): the Donate door — amount by chat prompt, execution through the
            // same NpcManager.donatePlayer call /town donate makes (refusals identical).
            if (name.contains("Donate…")) {
                ChatPrompt.ask(p, "§eDonation amount for " + selected.name + " (your own coin):", text -> {
                    try {
                        double amt = Double.parseDouble(text.trim());
                        p.sendMessage("§a" + manager.donatePlayer(p, selected, amt));
                    } catch (NumberFormatException ex) { p.sendMessage("§cAmount must be a number."); }
                    openTown(p, selected);
                }, () -> openTown(p, selected));
                return;
            }
            var tf = manager.factions().available() ? manager.factions().byId(UUID.fromString(selected.factionId)) : null;
            if (name.contains("Material chest") || name.contains("Food chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    // §67 addendum (1.5.26, NEW-2): the write goes through the manager's
                    // gated designation path — the canManage render gate is re-judged there.
                    String err = towns.designateStore(selected, tf, p.getUniqueId(),
                            name.contains("Material") ? "material" : "food", BuildEngine.locRef(target.getLocation()));
                    p.sendMessage(err == null ? "§aDesignated for " + selected.name + "." : "§c" + err);
                } else p.sendMessage("§cLook at a chest first.");
                openTown(p, selected); return;
            }
            if (name.contains("Mark build plot")) {
                String err = towns.designateStore(selected, tf, p.getUniqueId(), "plot", BuildEngine.locRef(p.getLocation()));
                p.sendMessage(err == null ? "§aBuild plot marked for " + selected.name + "." : "§c" + err);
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
                String err = towns.setTownMandate(selected, tf, p.getUniqueId(), next.name());
                p.sendMessage(err == null ? "§a" + selected.name + "'s Director mandate: " + next + "." : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Faction AI:") && tf != null) {
                String err = towns.setTownAi(selected, tf, p.getUniqueId(), !selected.aiEnabled, p.getName());
                p.sendMessage(err == null ? "§aFaction AI for " + selected.name + ": " + (selected.aiEnabled ? "ON" : "OFF")
                        + " — the Director " + (selected.aiEnabled ? "resumes deciding for this town under its mandate." : "makes no decisions for this town; citizens' lives continue.") : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Approve next project") && tf != null) {
                String err = towns.startNextProject(selected, tf, p.getUniqueId());
                p.sendMessage(err == null ? "§aProject started in " + selected.name + "." : "§c" + err);
                openTown(p, selected); return;
            }
            // §68 (1.5.34): the apartment upgrade — first click arms (the
            // button's lore carries the dip warning), second executes
            // through the same manager call as /town upgradeapartment.
            if (name.contains("Upgrade to apartment block") && tf != null) {
                if (!selected.id.equals(upgradeArm.get(p.getUniqueId()))) {
                    upgradeArm.put(p.getUniqueId(), selected.id);
                    p.sendMessage("§e" + com.argutus.npcs.logic.SeatMath.UPGRADE_WARNING);
                    openTown(p, selected); return;
                }
                upgradeArm.remove(p.getUniqueId());
                String err = manager.upgradeToApartment(p, selected, tf);
                p.sendMessage(err == null
                        ? "§a" + selected.name + "'s house plot is now an apartment building site — 6 beds at completion."
                        : "§c" + err);
                openTown(p, selected); return;
            }
            if (name.contains("Citizens of")) { openCitizens(p, selected); return; }
            // §67 (V-32): rename — the chat prompt judges the name (§48), this button executes renameTown.
            if (name.contains("Rename town") || name.startsWith("§cRename to")) {
                if (tf == null) return;
                String armed = renameArm.get(p.getUniqueId());
                if (armed != null && armed.startsWith(selected.id + ":")) {
                    String newName = armed.substring(selected.id.length() + 1);
                    renameArm.remove(p.getUniqueId());
                    String err = towns.renameTown(selected, tf, p.getUniqueId(), newName, p.getName());
                    p.sendMessage(err == null ? "§a" + newName + " it is." : "§c" + err);
                    openTown(p, selected);
                    return;
                }
                // §67 addendum 5 (1.5.30, GUI-flow S-2): the prompt's end lands back
                // on the town detail — armed, refused, or cancelled alike — mirroring
                // founding's automatic confirm screen (it used to strand in chat).
                ChatPrompt.ask(p, "§eNew name for " + selected.name + " (§48: unique server-wide):", typed -> {
                    String norm = TownNameMath.normalize(typed);
                    String err = towns.townNameError(norm, selected);
                    if (err != null) { p.sendMessage("§c" + err); openTown(p, selected); return; }
                    if (TownNameMath.sameName(norm, selected.name)) { p.sendMessage(selected.name + " is already named '" + norm + "'."); openTown(p, selected); return; }
                    renameArm.put(p.getUniqueId(), selected.id + ":" + norm);
                    p.sendMessage("§eRename " + selected.name + " to '" + norm + "'? Click Rename in the town detail again to confirm.");
                    openTown(p, selected);
                }, () -> openTown(p, selected));
                return;
            }
            // §67 (V-38): the mandate cap cycles in place.
            if (name.contains("Mandate cap:") && tf != null) {
                String[] caps = {"ADVISOR", "STEWARD", "VICEROY"};
                int idx = java.util.Arrays.asList(caps).indexOf(selected.mandateCap.toUpperCase());
                String err = towns.setMandateCap(selected, tf, p.getUniqueId(), caps[(idx + 1) % caps.length]);
                p.sendMessage(err == null ? "§a" + selected.name + "'s mandate cap: " + selected.mandateCap + "." : "§c" + err);
                openTown(p, selected); return;
            }
            // §67 (V-36): dissolve arms in the GUI — the text door's two-step, in place.
            if ((name.contains("Dissolve town") || name.startsWith("§cDissolve ")) && tf != null) {
                if (!selected.id.equals(dissolveArm.get(p.getUniqueId()))) {
                    dissolveArm.put(p.getUniqueId(), selected.id);
                    p.sendMessage("§eDissolving is two-step — click Dissolve again to confirm.");
                    openTown(p, selected);
                    return;
                }
                dissolveArm.remove(p.getUniqueId());
                String err = towns.dissolveTown(selected, tf, p.getUniqueId(), p.getName());
                p.sendMessage(err == null ? "§a" + selected.name + " dissolved." : "§c" + err);
                openTowns(p);
                return;
            }
            return;
        }
    }
}
