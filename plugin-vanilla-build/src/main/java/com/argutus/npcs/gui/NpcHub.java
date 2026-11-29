package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.logic.DreadMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.model.OwnerType;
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

/**
 * /npc GUI hub (SPEC GUI mandate): GUI-first management, commands
 * underneath, controller parity (everything is inventory clicks).
 * Panels: Hub / My Workers / Citizens / Hire (informed confirm) /
 * Payroll / Standing (infamy, outlaw, Dread, Tyrant, pull score) /
 * Town & Roads (tier, projects, approvals, departures, memorials) /
 * Stores designation.
 */
public final class NpcHub implements Listener {
    private static final String T = "§8Argutus NPCs";
    private final NpcManager manager;
    private TownHub townHub; // §36: wired by ArgutusNpcs.onEnable (the Towns panel lives in its own hub)
    public void setTownHub(TownHub townHub) { this.townHub = townHub; }
    private final Map<UUID, String> pendingHire = new HashMap<>(); // player -> "KIND:ROLE"
    private final Map<UUID, UUID> selectedNpc = new HashMap<>();
    private final Map<UUID, String> releaseArm = new HashMap<>(); // §38: player -> record id armed for the confirming click

    public NpcHub(NpcManager manager) { this.manager = manager; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static Inventory inv(String title, int size) {
        return Bukkit.createInventory(null, size, T + " · " + title);
    }

    public void openHub(Player p) {
        Inventory i = inv("Hub", 45);
        i.setItem(10, item(Material.IRON_PICKAXE, "§eMy Workers", "§7Hire, assign and manage workers"));
        i.setItem(12, item(Material.EMERALD, "§eCitizens", "§7Residents and service desks"));
        i.setItem(14, item(Material.WRITTEN_BOOK, "§eHire", "§7Bring in a new citizen or worker"));
        i.setItem(16, item(Material.GOLD_INGOT, "§ePayroll", "§7Daily wages, purses and costs"));
        i.setItem(19, item(Material.PAPER, "§eGazette", "§7Your faction's bulletin — on demand only"));
        i.setItem(21, item(Material.NAME_TAG, "§eStanding", "§7Infamy, outlaws, Dread, pull score"));
        i.setItem(23, item(Material.BRICKS, "§eTown & Roads", "§7Tier, projects, approvals, memorials"));
        i.setItem(25, item(Material.CHEST, "§eStores", "§7Designate material/food chests, plots, beds"));
        i.setItem(27, item(Material.COMPASS, "§eTransport & Tolls", "§7Routes, bridges, tunnels, subways, ships"));
        i.setItem(28, item(Material.IRON_BARS, "§ePrisoners", "§7War captives: ransom, exchange, work, release"));
        i.setItem(29, item(Material.PLAYER_HEAD, "§eFamily", "§7Households, children, elders, heirs"));
        i.setItem(30, item(Material.WRITABLE_BOOK, "§eRequests & Shadow", "§7Citizen wants, shadow board, infrastructure requests"));
        i.setItem(31, item(Material.SPLASH_POTION, "§eHealth & Plague", "§7Town health, outbreaks, quarantine, care"));
        i.setItem(32, item(Material.CLOCK, "§eSeason", "§7" + manager.seasonLine()));
        {
            var tf = factionOf(p);
            String tstate = tf == null ? "NPCs: (no faction)" : manager.toggleStateLine(NpcManager.factionKey(tf.id()));
            i.setItem(33, item(Material.LEVER, "§e" + tstate,
                    "§7Leader only. Turning OFF winds citizens down over days:",
                    "§7wages paid out, debts stay on the ledger, Dread is NOT forgiven.",
                    "§7Click to toggle (cooldown applies)."));
        }
        i.setItem(34, item(Material.BRICKS, "§eDesignate building", "§7Use YOUR OWN build as a school/prison/temple/... (checklist-gated)"));
        i.setItem(35, item(Material.LECTERN, "§eFaction Director", "§7Mandate, growth posture, briefing, activity log,", "§7claim-approval queue — claims are NEVER auto-bought"));
        i.setItem(36, item(Material.MAP, "§eNPC Factions", "§7Seeded NPC factions: stage, population, control"));
        i.setItem(37, item(Material.BOOK, "§ePolitics & Standing", "§7Your NPC-faction standing (full math), leader/persona,", "§7alliances, civil wars, officer proposals, abdication"));
        i.setItem(38, item(Material.PAPER, "§eBallots", "§7Open votes in your NPC faction — one ballot each,", "§7changeable until close; abstention is the default (§25.10)"));
        i.setItem(39, item(Material.COMPASS, "§eIdeology", "§7Citizen sympathy, movements, campaigns and defenses (§26)"));
        i.setItem(40, item(Material.SPYGLASS, "§eEspionage", "§7Citizen agents, banded reports, missions, sweeps (§25.11)", "§7Leader/officer only — reports are handler secrets"));
        i.setItem(41, item(Material.IRON_SWORD, "§eMercenary Board", "§7Bands, contracts, sellsword membership, founded bands (§29)", "§7One board, one law, posted prices — also /merc and /f mercenary"));
        i.setItem(42, item(Material.BEACON, "§eGreat Projects", "§7Monumental faction works (§30): roads, walls, cathedrals,", "§7harbors, halls — and THE GREAT WORK. Labor view + status."));
        i.setItem(43, item(Material.OAK_DOOR, "§eTowns", "§7Multiple towns per faction (§36): mayors by government,", "§7elections, guard-escorted exploration — also /town"));
        p.openInventory(i);
    }

    private List<NpcRecord> visibleTo(Player p) {
        List<NpcRecord> out = new ArrayList<>();
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        for (NpcRecord r : manager.records()) {
            if (r.state().name().equals("DEAD") || r.state().name().equals("QUIT")) continue;
            if (r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString())) out.add(r);
            else if (f != null && r.ownerType() == OwnerType.FACTION && r.ownerId().equals(f.id().toString())) out.add(r);
            else if (r.ownerType() == OwnerType.COMPANY && manager.companies().available()) {
                var co = manager.companies().byId(UUID.fromString(r.ownerId()));
                if (co != null && co.ceo().equals(p.getUniqueId())) out.add(r);
            }
        }
        return out;
    }

    private void openList(Player p, NpcKind kind) {
        Inventory i = inv(kind == NpcKind.WORKER ? "My Workers" : "Citizens", 54);
        int slot = 0;
        for (NpcRecord r : visibleTo(p)) {
            if (r.kind() != kind || slot >= 45) continue;
            var mods = manager.modifiersFor(r);
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name(),
                    "§7" + r.race() + " · " + r.role().name() + " · " + r.trait(),
                    "§7Level " + r.level() + " · state " + r.state().name(),
                    "§7Wage/day " + (long) mods.dailyWage() + " · rate " + (int) (mods.rateFraction() * 100) + "% of player",
                    "§7Purse " + (long) r.purseBalance() + " · unpaid " + r.unpaidDays() + "d",
                    "§aClick to manage"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openNpcDetail(Player p, NpcRecord r) {
        selectedNpc.put(p.getUniqueId(), r.id());
        Inventory i = inv("NPC " + r.name(), 27);
        List<String> headLore = new ArrayList<>(List.of(
                "§7" + r.race() + " · " + r.role().name() + " · " + r.trait() + " · level " + r.level(),
                "§7State " + r.state().name() + " · purse " + (long) r.purseBalance()));
        // §41 (1.5.6): donor provenance — shown only on citizens who were GIFTED to the town.
        if (!r.giftedByName().isBlank()) headLore.add("§7Gifted to the town by §f" + r.giftedByName());
        i.setItem(4, item(Material.PLAYER_HEAD, "§e" + r.name(), headLore.toArray(new String[0])));
        i.setItem(10, item(Material.RED_BED, "§eAssign bed here", "§7Sets this NPC's bed to your position"));
        i.setItem(12, item(Material.COMPASS, "§eSet work zone here", "§7Bounded work area centre = your position"));
        i.setItem(14, item(Material.CHEST, "§eSet output chest", "§7Look at a chest, then click"));
        i.setItem(16, item(Material.ENDER_PEARL, "§eRecall to me", "§7Teleport the NPC to you and re-anchor"));
        // §38: release to the town — only the owner's own household workers carry the button.
        if (r.kind() == NpcKind.WORKER && r.ownerType() == OwnerType.PLAYER && r.ownerId().equals(p.getUniqueId().toString())) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            boolean armed = r.id().toString().equals(releaseArm.get(p.getUniqueId()));
            i.setItem(20, item(Material.EMERALD, armed ? "§cRelease to the town — click again to CONFIRM" : "§aRelease to the town",
                    "§7" + r.name() + " becomes a citizen of " + (f == null ? "your faction" : f.name()),
                    "§7Counts toward its population · paid on the faction's rails",
                    "§7Keeps name, role, level, XP and purse",
                    "§cPERMANENT — one-way (§38)"));
        }
        // §40: the baker's auto-find wheat toggle — bakers only.
        if (r.role() == NpcRole.BAKER) {
            i.setItem(24, item(Material.WHEAT, "§eAuto-find wheat: " + (r.bakerAutoFind() ? "§aON" : "§cOFF"),
                    "§7ON: he sources wheat from the whole town storage",
                    "§7(assigned chest, material, food, town stores)",
                    "§7OFF: only from his assigned chest",
                    "§7(material chest while he has none) — click to flip"));
        }
        i.setItem(22, item(Material.LAVA_BUCKET, "§cFire / release", "§7Dismiss this NPC (no fee back)"));
        i.setItem(26, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openHire(Player p) {
        Inventory i = inv("Hire", 54);
        int slot = 0;
        for (NpcRole role : NpcRole.values()) {
            if (!role.isWorkerRole()) continue;
            i.setItem(slot++, item(materialFor(role), "§eWorker: " + role.name(), "§7Click for cost breakdown"));
        }
        for (NpcRole role : List.of(NpcRole.RESIDENT, NpcRole.BANKER, NpcRole.BROKER, NpcRole.SHOPKEEPER)) {
            i.setItem(slot++, item(Material.EMERALD, "§aCitizen: " + role.name(), "§7Click for cost breakdown"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private static Material materialFor(NpcRole role) {
        return switch (role) {
            case FARMER -> Material.WHEAT;
            case BAKER -> Material.BREAD;
            case WOODCUTTER -> Material.OAK_LOG;
            case FISHER -> Material.FISHING_ROD;
            case MINER -> Material.IRON_PICKAXE;
            case DIGGER -> Material.IRON_SHOVEL;
            case GUARD -> Material.IRON_SWORD;
            case HAULER -> Material.CHEST;
            case BUILDER -> Material.BRICKS;
            default -> Material.PAPER;
        };
    }

    private void openHireConfirm(Player p, NpcKind kind, NpcRole role) {
        pendingHire.put(p.getUniqueId(), kind.name() + ":" + role.name());
        double fee = kind == NpcKind.WORKER
                ? manager.plugin().getConfig().getDouble("workers.hire-fee", 100)
                : manager.plugin().getConfig().getDouble("citizens.hire-fee", 50);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        String ownerKey = kind == NpcKind.CITIZEN && f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        int effThr = DreadMath.effectiveThreshold(manager.plugin().getConfig().getInt("dread.threshold", 3), f == null ? null : f.governmentId());
        fee = Math.round(fee * DreadMath.hireFeeMult(manager.dreadStacks(ownerKey), effThr) * 100.0) / 100.0;
        double wage = kind == NpcKind.WORKER
                ? manager.plugin().getConfig().getDouble("workers.base-wage-per-day", 25)
                : manager.plugin().getConfig().getDouble("citizens.daily-wage", 10);
        Inventory i = inv("Confirm hire", 27);
        i.setItem(4, item(Material.WRITTEN_BOOK, "§eHire " + kind.name().toLowerCase() + " " + role.name(),
                "§7Hire fee (burned): §f" + (long) fee,
                "§7Wage: §f" + (long) wage + "/day §7into their purse",
                "§7Food: §f2 units/day §7from your food chest",
                "§7Unpaid 1d = warning, 2d = strike, 3d = quit/migrate",
                "§7Output goes to chests only — no money/XP farming"));
        i.setItem(11, item(Material.GREEN_WOOL, "§aConfirm"));
        i.setItem(15, item(Material.RED_WOOL, "§cCancel"));
        p.openInventory(i);
    }

    private void openPayroll(Player p) {
        Inventory i = inv("Payroll", 54);
        double total = 0;
        int slot = 0;
        for (NpcRecord r : visibleTo(p)) {
            var mods = manager.modifiersFor(r);
            total += mods.dailyWage();
            if (slot < 45) i.setItem(slot++, item(Material.PAPER, "§e" + r.name(),
                    "§7Wage/day " + (long) mods.dailyWage() + " · purse " + (long) r.purseBalance(),
                    "§7Unpaid days: " + r.unpaidDays()));
        }
        i.setItem(49, item(Material.GOLD_INGOT, "§eTotal daily wages: " + (long) total));
        var pf = factionOf(p);
        String warn = manager.foodWarning(pf);
        if (warn != null) i.setItem(45, item(Material.WHEAT, "§c" + warn));
        p.openInventory(i);
    }

    private void openStanding(Player p) {
        Inventory i = inv("Standing", 54);
        int infamy = manager.infamyOf(p.getUniqueId());
        boolean outlaw = manager.isOutlaw(p.getUniqueId());
        var myRec = manager.town().atrocity.get(p.getUniqueId().toString());
        double debt = myRec == null ? 0 : ((Number) myRec.getOrDefault("debt", 0.0)).doubleValue();
        Double bounty = manager.town().bounties.get(p.getUniqueId().toString());
        i.setItem(4, item(Material.NAME_TAG, "§eYour standing",
                "§7Infamy: §f" + infamy + (outlaw ? " §c(OUTLAW)" : ""),
                "§7Reparation debt: §f" + (long) debt,
                bounty != null ? "§cBounty on you: " + (long) (double) bounty : "§7No bounty on you"));
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f != null) {
            int stacks = manager.dreadStacks(NpcManager.factionKey(f.id()));
            boolean tyrant = manager.ownerIsTyrant(NpcManager.factionKey(f.id()), f.governmentId());
            i.setItem(13, item(Material.WITHER_SKELETON_SKULL, "§e" + f.name(),
                    "§7Dread: §f" + stacks + (tyrant ? " §c(TYRANT — general strike, tiers frozen)" : ""),
                    "§7Population tier: §f" + manager.tierOf(f.id()).name(),
                    "§7Pull score (migration): §f" + (long) manager.pullScore(f, null),
                    "§7Grievances held: §f" + manager.town().grievances.stream().filter(g -> g.startsWith(f.id() + "|")).count()));
        }
        int slot = 18;
        for (var e : manager.town().atrocity.entrySet()) {
            UUID who = UUID.fromString(e.getKey());
            if (manager.isOutlaw(who) && slot < 45) {
                i.setItem(slot++, item(Material.SKELETON_SKULL, "§cOutlaw: " + Bukkit.getOfflinePlayer(who).getName(),
                        "§7Infamy " + manager.infamyOf(who),
                        manager.town().bounties.containsKey(e.getKey())
                                ? "§7Bounty: " + (long) (double) manager.town().bounties.get(e.getKey()) : "§7No funded bounty"));
            }
        }
        long thefts = manager.town().crimeLog.stream().filter(l -> l.startsWith("THEFT|")).count();
        long caught = manager.town().crimeLog.stream().filter(l -> l.startsWith("THEFT|caught")).count();
        long smuggled = manager.town().crimeLog.stream().filter(l -> l.startsWith("SMUGGLE|")).count();
        i.setItem(22, item(Material.COAL, "§eCrime (server log)",
                "§7Thefts: " + thefts + " (caught " + caught + ")",
                "§7Smuggling incidents: " + smuggled,
                "§7Shadow-board postings: " + manager.town().shadowBoard.size()));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openTown(Player p) {
        Inventory i = inv("Town & Roads", 54);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) {
            i.setItem(4, item(Material.BARRIER, "§cNo faction", "§7Towns belong to factions."));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        PopulationTiers.Tier tier = manager.tierOf(f.id());
        i.setItem(4, item(Material.BRICKS, "§e" + f.name() + " — " + tier.name(),
                "§7Hamlet 5 · Town 10 · City 20 housed+fed+paid citizens",
                "§7Government: " + f.governmentId() + " · Doctrine: " + f.doctrineId()));
        var active = manager.build().activeProject(f.id());
        if (active != null) {
            String[] blocks = String.valueOf(active.get("blocks")).split(" ");
            int placed = ((Number) active.get("placed")).intValue();
            i.setItem(13, item(Material.CRAFTING_TABLE, "§eBuilding: " + active.get("template"),
                    "§7Progress: " + placed + " / " + blocks.length + " blocks",
                    "§7Materials come from the faction material chest"));
            i.setItem(22, item(Material.BARRIER, "§cCancel project", "§7Cancel mode: " + manager.town().storeFor(NpcManager.factionKey(f.id())).getOrDefault("cancelMode", "stay")));
        } else {
            i.setItem(13, item(Material.PAPER, "§7No active project", "§7Projects auto-start when tier + plot + materials allow"));
        }
        int slot = 27;
        for (String industry : manager.pendingApprovals(f.id())) {
            if (slot < 45) i.setItem(slot++, item(Material.WRITABLE_BOOK, "§eApprove NPC company: " + industry,
                    "§7Your government requires leader approval", "§aClick to found it"));
        }
        long roads = manager.town().roads.stream().filter(r -> f.id().toString().equals(String.valueOf(r.get("faction-id")))).count();
        i.setItem(45, item(Material.DIRT_PATH, "§eRoads: " + roads, "§7Build with /npc road a, then /npc road b"));
        i.setItem(46, item(Material.POPPY, "§eMemorials", "§7The dead and their purse waterfalls"));
        i.setItem(47, item(Material.MAP, "§eDepartures", "§7Who left, where to, and why"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openMemorials(Player p) {
        Inventory i = inv("Memorials", 54);
        int slot = 0;
        var list = new ArrayList<>(manager.town().memorials);
        Collections.reverse(list);
        for (var m : list) {
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.POPPY, "§e" + m.get("name"),
                    "§7" + m.get("race") + " · " + m.get("role"),
                    "§7Purse " + (long) ((Number) m.get("purse")).doubleValue()
                            + " → funeral " + (long) ((Number) m.get("funeral")).doubleValue()
                            + ", estate " + (long) ((Number) m.get("estate")).doubleValue(),
                    "§7Household: " + String.valueOf(m.get("household"))));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openDepartures(Player p) {
        Inventory i = inv("Departures", 54);
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        int slot = 0;
        var list = new ArrayList<>(manager.town().departures);
        Collections.reverse(list);
        for (String d : list) {
            String[] parts = d.split("\\|");
            if (parts.length < 5) continue;
            if (f != null && !parts[0].equals(f.id().toString())) continue;
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.MAP, "§e" + parts[1] + " → " + parts[2], "§7" + parts[3], "§7" + parts[4]));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, Integer> gazettePage = new HashMap<>();

    /** Gazette (SPEC §24.1): on-demand faction bulletin from the NPC event log. Never auto-posted, never bridged. */
    public void openGazette(Player p) {
        boolean ops = p.hasPermission("argutusnpcs.admin");
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        List<String> lines = manager.gazetteLines(f, ops);
        int page = gazettePage.getOrDefault(p.getUniqueId(), 0);
        int perPage = 21;
        int pages = Math.max(1, (lines.size() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        Inventory i = inv("Gazette" + (ops ? " (server)" : f == null ? "" : " — " + f.name()), 54);
        if (lines.isEmpty()) {
            i.setItem(4, item(Material.PAPER, "§7No news", "§7Nothing has happened yet. It will."));
        }
        for (int s = 0; s < perPage; s++) {
            int idx = page * perPage + s;
            if (idx >= lines.size()) break;
            String line = lines.get(idx);
            i.setItem(s, item(Material.PAPER, "§e·", "§f" + (line.length() > 90 ? line.substring(0, 90) + "…" : line)));
        }
        if (page > 0) i.setItem(45, item(Material.ARROW, "§eGazette prev"));
        if (page < pages - 1) i.setItem(53, item(Material.ARROW, "§eGazette next"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    public void openStoresPublic(Player p) { openStores(p); }

    /** Designate-your-own-build panel (INTERFACE LAW: the GUI door for /npc designate). */
    public void openDesignate(Player p) {
        Inventory i = inv("Designate Building", 27);
        String[] types = {"SCHOOL", "PRISON", "JAIL", "TEMPLE", "SHRINE", "CATHEDRAL", "PORT", "WAREHOUSE"};
        Material[] mats = {Material.BOOK, Material.IRON_BARS, Material.IRON_DOOR, Material.BEACON,
                Material.STONE_BRICKS, Material.QUARTZ_BLOCK, Material.OAK_BOAT, Material.BARREL};
        for (int t = 0; t < types.length; t++) {
            var req = com.argutus.npcs.logic.BuildingValidator.requiredPoints(types[t]);
            i.setItem(t, item(mats[t], "§eDesignate: " + types[t],
                    "§7Stand inside your build. Required points: " + (req.isEmpty() ? "none" : String.join(", ", req)),
                    "§7Set points with /npc point <name>. Checklist must be green."));
        }
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openStores(Player p) {
        Inventory i = inv("Stores", 27);
        i.setItem(10, item(Material.CHEST, "§eMaterial chest", "§7Look at a chest and click — building + worker output"));
        i.setItem(12, item(Material.BREAD, "§eFood chest", "§7Look at a chest and click — daily food draw"));
        i.setItem(14, item(Material.GRASS_BLOCK, "§eMark build plot here", "§7Town projects start at your position"));
        i.setItem(16, item(Material.LEVER, "§eToggle cancel mode", "§7stay = cancelled projects remain; dismantle = blocks removed"));
        i.setItem(18, item(Material.IRON_BARS, "§ePrison point here", "§7Captured prisoners are held at your position (stockade)"));
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String title = e.getView().getTitle();
        String name = clicked.getItemMeta().getDisplayName();
        if (name.equals("§7Back")) { openHub(p); return; }
        if (title.endsWith("Hub")) {
            if (name.contains("My Workers")) openList(p, NpcKind.WORKER);
            else if (name.contains("Citizens")) openList(p, NpcKind.CITIZEN);
            else if (name.contains("Hire")) openHire(p);
            else if (name.contains("Payroll")) openPayroll(p);
            else if (name.contains("Gazette")) { gazettePage.put(p.getUniqueId(), 0); openGazette(p); }
            else if (name.contains("Standing")) openStanding(p);
            else if (name.contains("Town & Roads")) openTown(p);
            else if (name.contains("Stores")) openStores(p);
            else if (name.contains("Transport & Tolls")) openTransport(p);
            else if (name.contains("Prisoners")) openPrisoners(p);
            else if (name.contains("Family")) openFamily(p);
            else if (name.contains("Requests & Shadow")) openRequests(p);
            else if (name.contains("Health & Plague")) openHealth(p);
            else if (name.contains("Season")) p.sendMessage("§e" + manager.seasonLine());
            else if (name.startsWith("§eNPCs: ")) {
                String err = manager.toggleNpcs(p);
                var tf = factionOf(p);
                p.sendMessage(err == null ? "§a" + (tf == null ? "Toggled." : manager.toggleStateLine(NpcManager.factionKey(tf.id()))) : "§c" + err);
                openHub(p);
            }
            else if (name.contains("Designate building")) openDesignate(p);
            else if (name.contains("Faction Director")) openDirector(p);
            else if (name.contains("NPC Factions")) openFactions(p);
            else if (name.contains("Politics & Standing")) openPolitics(p);
            else if (name.contains("Ballots")) openBallots(p);
            else if (name.contains("Espionage")) openEspionage(p);
            else if (name.contains("Ideology")) openIdeology(p);
            else if (name.contains("Mercenary Board")) { manager.mercenary().openBoard(p); return; }
            else if (name.contains("Great Projects")) openProjects(p);
            else if (name.contains("Towns")) { if (townHub != null) townHub.openTowns(p); return; }
            return;
        }
        if (title.endsWith("Great Projects")) {
            var f = factionOf(p);
            if (name.startsWith("§ePropose: ")) {
                String err = manager.proposeProject(p, name.substring("§ePropose: ".length()), "", "");
                p.sendMessage(err == null ? "§aDraft proposed — approve it here or via /npc project approve <id>." : "§c" + err);
                openProjects(p); return;
            }
            String loreId = null;
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore()) if (l.startsWith("§8id:")) loreId = l.substring(5);
            if (loreId != null) { selectedProject.put(p.getUniqueId(), loreId); openProjects(p); return; }
            String sel = selectedProject.get(p.getUniqueId());
            if (sel != null && f != null) {
                String err = null; String verb = "";
                if (name.contains("Approve selected")) { err = manager.approveProject(p, sel); verb = "approved"; }
                else if (name.contains("Pause/Resume selected")) {
                    var rec = manager.projects().projects.get(sel);
                    err = manager.projectControl(p, sel, rec != null && "PAUSED".equals(rec.state) ? "resume" : "pause"); verb = "toggled";
                }
                else if (name.contains("Abandon selected")) { err = manager.projectControl(p, sel, "abandon"); verb = "abandoned"; }
                else if (name.contains("Demolish selected")) { err = manager.projectControl(p, sel, "demolish"); verb = "demolished"; }
                if (!verb.isBlank()) p.sendMessage(err == null ? "§aProject " + verb + "." : "§c" + err);
            }
            openProjects(p); return;
        }
        if (title.endsWith("Politics")) {
            var pf = factionOf(p);
            if (name.contains("Abdicate")) {
                String err = manager.abdicate(p);
                p.sendMessage(err == null ? "§aAbdicated — the Director resumes control; existing land is never stripped." : "§c" + err);
            } else if (name.contains("Propose WAR")) {
                String err = manager.officerPropose(p, "WAR", "officer proposal from the Politics panel");
                p.sendMessage(err == null ? "§aWar proposal recorded (officers propose; they cannot declare)." : "§c" + err);
            } else if (name.contains("Propose ALLIANCE")) {
                String err = manager.officerPropose(p, "ALLIANCE", "officer proposal from the Politics panel");
                p.sendMessage(err == null ? "§aAlliance proposal recorded — it feeds the Director's daily diplomacy." : "§c" + err);
            } else if (name.contains("Open Ballots")) { openBallots(p); return; }
            else if (name.contains("Open Ideology")) { openIdeology(p); return; }
            else return;
            openPolitics(p);
            return;
        }
        if (title.endsWith("Ballots")) {
            // Option buttons carry the ballot id in lore ("§8ballot:<id>"); the button name is the option.
            String bid = null;
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore()) if (l.startsWith("§8ballot:")) bid = l.substring(9);
            if (bid != null && name.startsWith("§eVote: ")) {
                String err = manager.castBallot(p, bid, name.substring("§eVote: ".length()));
                p.sendMessage(err == null ? "§aBallot cast — exactly one vote, no privilege. Changeable until close." : "§c" + err);
                openBallots(p);
            }
            return;
        }
        if (title.endsWith("Ideology")) {
            String tid = idFromLore(clicked);
            if (name.startsWith("§eTarget: ") && tid != null) {
                ideologyTarget.put(p.getUniqueId(), tid);
                openIdeology(p);
                return;
            }
            String targetName = null;
            String tid2 = ideologyTarget.get(p.getUniqueId());
            if (tid2 != null) {
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid2)) targetName = o.name();
            }
            if (name.contains("Start campaign")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first (the map items above)."); return; }
                String err = manager.startCampaign(p, targetName, "");
                p.sendMessage(err == null ? "§aCampaign running toward " + targetName + "." : "§c" + err);
            } else if (name.contains("Stop campaign")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first."); return; }
                String err = manager.stopCampaign(p, targetName);
                p.sendMessage(err == null ? "§aCampaign stopped." : "§c" + err);
            } else if (name.contains("Censorship")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String err = manager.setDefense(p, "censorship", String.valueOf(ee == null || !ee.censorship));
                p.sendMessage(err == null ? "§aCensorship toggled." + (ef != null && ef.governmentId().equalsIgnoreCase("republic") ? " §eRepublic liberty cost: citizen strike risk rises while active — named, not hidden." : "") : "§c" + err);
            } else if (name.contains("Border controls")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String err = manager.setDefense(p, "borders", String.valueOf(ee == null || !ee.borderControls));
                p.sendMessage(err == null ? "§aBorder controls toggled (vectors cut; trade pays the price)." : "§c" + err);
            } else if (name.contains("Counter-propaganda +10")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String err = manager.setDefense(p, "counter", String.valueOf((ee == null ? 0 : ee.counterPropagandaPerDay) + 10));
                p.sendMessage(err == null ? "§aCounter-propaganda raised by 10/day (treasury-funded drift war)." : "§c" + err);
            } else if (name.contains("Purge movement")) {
                var ef = factionOf(p);
                var ee = ef == null ? null : manager.sympathyEntry(ef, !manager.phase9().isNpcFaction(ef.id().toString()));
                String chal = ee == null ? "" : com.argutus.npcs.logic.IdeologyPressure.leadingChallenger(ee.sympathy, ef == null ? "" : ef.governmentId());
                if (chal.isBlank()) { p.sendMessage("§cNo challenger movement to purge."); return; }
                String err = manager.setDefense(p, "purge", chal);
                p.sendMessage(err == null ? "§aPurge carried out — sympathy falls, Dread rises, the roads out are busy." : "§c" + err);
            } else return;
            openIdeology(p);
            return;
        }
        if (title.endsWith("Espionage")) {
            if (clicked.getItemMeta().getLore() != null) for (String l : clicked.getItemMeta().getLore())
                if (l.startsWith("§8agent:")) { spyAgent.put(p.getUniqueId(), l.substring(8)); p.sendMessage("§aAgent selected: " + l.substring(8)); openEspionage(p); return; }
            String tid = idFromLore(clicked);
            if (name.startsWith("§eTarget: ") && tid != null) { spyTarget.put(p.getUniqueId(), tid); openEspionage(p); return; }
            String targetName = null;
            String tid2 = spyTarget.get(p.getUniqueId());
            if (tid2 != null && manager.factions().available())
                for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid2)) targetName = o.name();
            String agentName = spyAgent.get(p.getUniqueId());
            if (name.contains("Plant selected citizen")) {
                var sel = selectedNpc.get(p.getUniqueId());
                var rec = sel == null ? null : manager.recordById(sel.toString());
                if (rec == null) { p.sendMessage("§cSelect a citizen first (Citizens page → click the citizen)."); return; }
                if (targetName == null) { p.sendMessage("§cPick a target faction first (the map items above)."); return; }
                String err = manager.plantAgent(p, rec.name(), targetName);
                p.sendMessage(err == null ? "§aPlanted: " + rec.name() + " now lives in " + targetName + " under cover." : "§c" + err);
            } else if (name.contains("Recall selected agent")) {
                if (agentName == null) { p.sendMessage("§cSelect an agent first (the heads above)."); return; }
                String err = manager.recallAgent(p, agentName);
                p.sendMessage(err == null ? "§a" + agentName + " recalled home." : "§c" + err);
            } else if (name.contains("Cycle mission")) {
                if (agentName == null) { p.sendMessage("§cSelect an agent first (the heads above)."); return; }
                var f2 = factionOf(p);
                String cur = "OBSERVE";
                if (f2 != null) for (NpcRecord a : manager.agentsOf(f2.id())) if (a.name().equals(agentName)) cur = a.coverMission().isBlank() ? "OBSERVE" : a.coverMission();
                String[] cycle = {"OBSERVE", "STEAL_FUNDS", "STEAL_DOCUMENTS", "SABOTAGE", "BOOST"};
                int idx = java.util.Arrays.asList(cycle).indexOf(cur);
                String next = cycle[(idx + 1) % cycle.length];
                String err = manager.setAgentMission(p, agentName, next);
                p.sendMessage(err == null ? "§a" + agentName + "'s mission: " + next + " (resolves daily; exposure rolls apply)." : "§c" + err);
            } else if (name.contains("Pull report")) {
                if (targetName == null) { p.sendMessage("§cPick a target faction first."); return; }
                String err = manager.demandReport(p, targetName);
                p.sendMessage(err == null ? "§aReport compiled — read it here or with /npc spy reports." : "§c" + err);
            } else if (name.contains("Fund sweeps")) {
                var f2 = factionOf(p);
                double cur = f2 == null ? 0 : manager.espionage().sweepFunding.getOrDefault(f2.id().toString(), 0.0);
                String err = manager.fundSweep(p, cur + 25);
                p.sendMessage(err == null ? "§aSweep funding: " + (long) (cur + 25) + "/day." : "§c" + err);
            } else if (name.contains("Stop sweeps")) {
                String err = manager.fundSweep(p, 0);
                p.sendMessage(err == null ? "§aSweeps stopped." : "§c" + err);
            } else return;
            openEspionage(p);
            return;
        }
        if (title.endsWith("Director")) {
            var f = factionOf(p);
            if (f == null) return;
            if (manager.phase9().isNpcFaction(f.id().toString())) return; // NPC factions: read-only panel
            boolean leader = f.leader() != null && f.leader().equals(p.getUniqueId());
            var de = manager.phase9().directorFor(f.id().toString());
            if (name.contains("Mandate:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the mandate."); return; }
                var vals = com.argutus.npcs.logic.FactionDirectorMath.Mandate.values();
                var next = vals[(de.mandate.ordinal() + 1) % vals.length];
                var cap = com.argutus.npcs.logic.FactionDirectorMath.mandateCap(f.governmentId());
                if (next.ordinal() > cap.ordinal()) next = com.argutus.npcs.logic.FactionDirectorMath.Mandate.OFF;
                de.mandate = next;
                manager.save();
                p.sendMessage("§aDirector mandate: " + next);
            } else if (name.contains("Posture:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the posture."); return; }
                var vals = com.argutus.npcs.logic.GrowthLoopMath.Posture.values();
                de.posture = vals[(de.posture.ordinal() + 1) % vals.length];
                manager.save();
                p.sendMessage("§aGrowth posture: " + de.posture);
            } else if (name.contains("Approve claim")) {
                if (!leader) { p.sendMessage("§cClaims are the leader's signature."); return; }
                String err = manager.approveQueuedClaim(p);
                p.sendMessage(err == null ? "§aClaim approved and bought." : "§c" + err);
            } else if (name.contains("Undo last")) {
                if (!leader) { p.sendMessage("§cOnly the leader can undo Director actions."); return; }
                String err = manager.undoDirectorAction(p);
                p.sendMessage(err == null ? "§aUndone." : "§c" + err);
            } else if (name.contains("Auto-plot:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-plot opt-in."); return; }
                de.autoPlot = !de.autoPlot;
                manager.save();
                p.sendMessage("§aDirector auto-plot: " + (de.autoPlot ? "ON" : "OFF") + " (VICEROY only; off stops future auto-plots, in-progress builds finish)");
            } else if (name.contains("Auto-plan:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-plan opt-in."); return; }
                de.autoPlan = !de.autoPlan;
                manager.save();
                p.sendMessage("§aDirector auto-plan: " + (de.autoPlan ? "ON" : "OFF") + " (VICEROY only; off stops future auto-approvals, in-progress builds finish)");
            } else if (name.contains("Auto-chest:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the auto-chest opt-in."); return; }
                de.autoChest = !de.autoChest;
                manager.save();
                p.sendMessage("§aDirector auto-chest: " + (de.autoChest ? "ON" : "OFF") + " (VICEROY only; off stops future auto-designations, designations already made stay)");
            } else if (name.contains("Terraform:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the terraform switch."); return; }
                de.terraform = !de.terraform;
                manager.save();
                p.sendMessage("§aDirector terraform: " + (de.terraform ? "ON" : "OFF") + " (§35 site prep at project starts; off stops future site prep, projects already started finish as planned)");
            } else if (name.contains("Away-work:")) {
                if (!leader) { p.sendMessage("§cOnly the faction leader sets the away-work switch."); return; }
                de.awayWork = !de.awayWork;
                manager.save();
                p.sendMessage("§aDirector away-work: " + (de.awayWork ? "ON" : "OFF") + " (§37 self-running NPCs; off stops future daily simulation, live work is unaffected)");
            } else if (name.contains("Approve state company")) {
                if (!leader) { p.sendMessage("§cOnly the leader approves state companies."); return; }
                String done = manager.foundStateCompany(f, de.stateCompanyMax, de.stateCompanyBudgetCap, de.industryWhitelist, null);
                if (done == null) p.sendMessage("§cCould not found a state company (government gate, caps, budget, or no CEO available).");
                else {
                    com.argutus.npcs.store.NpcFactionStore.logActivity(de, manager.town().dayIndex, "FOUND_COMPANY", 0, "Panel-approved: " + done, "-", "-");
                    manager.save();
                    p.sendMessage("§aFounded: " + done);
                }
            } else return;
            openDirector(p);
            return;
        }
        if (title.endsWith("NPC Factions")) return;
        if (title.contains("Gazette")) {
            if (name.contains("Gazette next")) { gazettePage.merge(p.getUniqueId(), 1, Integer::sum); openGazette(p); }
            else if (name.contains("Gazette prev")) { gazettePage.merge(p.getUniqueId(), -1, (a, b) -> Math.max(0, a + b)); openGazette(p); }
            return;
        }
        if (title.endsWith("My Workers") || title.endsWith("Citizens")) {
            for (NpcRecord r : visibleTo(p)) {
                if (name.equals("§e" + r.name())) { openNpcDetail(p, r); return; }
            }
            return;
        }
        if (title.contains("NPC ") && selectedNpc.containsKey(p.getUniqueId())) {
            NpcRecord r = null;
            for (NpcRecord rec : manager.records()) if (rec.id().equals(selectedNpc.get(p.getUniqueId()))) r = rec;
            if (r == null) return;
            if (name.contains("Assign bed")) {
                r.setBedRef(BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aBed assigned for " + r.name() + " at your position.");
            } else if (name.contains("work zone")) {
                r.setZoneRef(BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aWork zone set for " + r.name() + ".");
            } else if (name.contains("output chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    r.setChestRef(BuildEngine.locRef(target.getLocation()));
                    p.sendMessage("§aOutput chest set for " + r.name() + ".");
                } else { p.sendMessage("§cLook at a chest first."); return; }
            } else if (name.contains("Recall")) {
                r.setAnchorRef(BuildEngine.locRef(p.getLocation()));
                manager.despawn(r);
                manager.spawn(r);
                p.sendMessage("§a" + r.name() + " recalled.");
            } else if (name.contains("Release to the town")) {
                // §38 two-click confirm (the execute-arm discipline): first click checks the gates and arms.
                if (!r.id().toString().equals(releaseArm.get(p.getUniqueId()))) {
                    String err = manager.releaseCheck(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    releaseArm.put(p.getUniqueId(), r.id().toString());
                    p.sendMessage("§eRelease is PERMANENT — click Release to the town again to confirm.");
                } else {
                    releaseArm.remove(p.getUniqueId());
                    String err = manager.releaseToTown(p, r);
                    if (err != null) { p.sendMessage("§c" + err); return; }
                    p.sendMessage("§a" + r.name() + " released — now a citizen of the town.");
                    openHub(p);
                    return;
                }
            } else if (name.contains("Auto-find wheat")) {
                String err = manager.bakerDirectCheck(p, r);
                if (err != null) { p.sendMessage("§c" + err); return; }
                r.setBakerAutoFind(!r.bakerAutoFind());
                p.sendMessage("§a" + r.name() + " — auto-find wheat now " + (r.bakerAutoFind() ? "ON (searches the town's storage)" : "OFF (his assigned chest only)") + ".");
            } else if (name.contains("Fire")) {
                manager.fire(p, r);
                p.sendMessage("§e" + r.name() + " dismissed.");
                openHub(p);
                return;
            } else return;
            manager.save();
            openNpcDetail(p, r);
            return;
        }
        if (title.endsWith("Hire")) {
            if (name.startsWith("§eWorker: ")) {
                openHireConfirm(p, NpcKind.WORKER, NpcRole.valueOf(name.substring("§eWorker: ".length())));
            } else if (name.startsWith("§aCitizen: ")) {
                openHireConfirm(p, NpcKind.CITIZEN, NpcRole.valueOf(name.substring("§aCitizen: ".length())));
            }
            return;
        }
        if (title.endsWith("Confirm hire")) {
            if (name.contains("Confirm")) {
                String spec = pendingHire.remove(p.getUniqueId());
                if (spec != null) {
                    String[] parts = spec.split(":");
                    String err = manager.hire(p, NpcKind.valueOf(parts[0]), NpcRole.valueOf(parts[1]));
                    p.sendMessage(err == null ? "§aHired! Assign a bed, zone and chest from the roster." : "§c" + err);
                }
                openHub(p);
            } else if (name.contains("Cancel")) {
                pendingHire.remove(p.getUniqueId());
                openHire(p);
            }
            return;
        }
        if (title.endsWith("Town & Roads")) {
            if (name.startsWith("§eApprove NPC company: ")) {
                String industry = name.substring("§eApprove NPC company: ".length());
                boolean ok = manager.approveNpcCompany(p, industry);
                p.sendMessage(ok ? "§aNPC company founded." : "§cCould not found it (needs a resident citizen CEO candidate and treasury loan).");
                openTown(p);
            } else if (name.contains("Cancel project")) {
                var f = manager.factions().factionOf(p.getUniqueId());
                var active = f == null ? null : manager.build().activeProject(f.id());
                if (active != null) { manager.build().cancelProject(active); manager.save(); p.sendMessage("§eProject cancelled."); }
                openTown(p);
            } else if (name.contains("Memorials")) openMemorials(p);
            else if (name.contains("Departures")) openDepartures(p);
            return;
        }

        if (title.endsWith("Designate Building")) {
            if (name.startsWith("§eDesignate: ")) {
                String type = name.substring("§eDesignate: ".length()).trim();
                String err = manager.designateBuilding(p, type);
                p.sendMessage(err == null ? "§aDesignated! The building is in service — plaque credits you as builder." : "§c" + err);
                if (err == null) openHub(p); else openDesignate(p);
            }
            return;
        }
        if (title.endsWith("Transport & Tolls")) {
            var f = factionOf(p);
            if (name.contains("Mark point A")) { markA.put(p.getUniqueId(), p.getLocation()); p.sendMessage("§aPoint A marked."); openTransport(p); }
            else if (name.contains("Mark point B")) { markB.put(p.getUniqueId(), p.getLocation()); p.sendMessage("§aPoint B marked."); openTransport(p); }
            else if (name.contains("Build PORT")) {
                if (f == null) { p.sendMessage("§cPorts belong to factions."); return; }
                var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                manager.build().startProject(f, "PORT", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                p.sendMessage("§aPORT project queued — builders raise it from the material chest.");
                openTransport(p);
            } else if (name.startsWith("§eBuild: ") || name.contains("Build: Sea route")) {
                if (f == null) { p.sendMessage("§cRoads and routes belong to factions."); return; }
                Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
                if (a == null || b == null) { p.sendMessage("§cMark A and B first."); return; }
                Object proj = null;
                if (name.contains("Road")) proj = manager.build().startRoad(f, a, b);
                else if (name.contains("Bridge")) proj = manager.build().startBridge(f, a, b, com.argutus.npcs.logic.TransportMath.BridgeTier.WOOD);
                else if (name.contains("Tunnel")) proj = manager.build().startTunnel(f, a, b, false);
                else if (name.contains("Subway")) proj = manager.build().startTunnel(f, a, b, true);
                else if (name.contains("Sea route")) {
                    if (manager.build().completedCount(f.id(), "PORT") < 1) { p.sendMessage("§cBuild a PORT first (button above)."); return; }
                    var route = manager.build().createSeaRoute(f, a, b);
                    p.sendMessage(route == null ? "§cCould not chart that route." : "§aSea route charted — commission a ship to open it.");
                    openTransport(p);
                    return;
                }
                p.sendMessage(proj == null ? "§cCould not start that project." : "§aProject started — builders will work from the material chest.");
                openTransport(p);
            } else if (name.startsWith("§eRequest: ")) {
                if (f == null) return;
                Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
                var ownerB = b == null ? null : manager.factions().claimOwnerAt(b);
                if (ownerB == null || a == null) { p.sendMessage("§cMark B must be on another faction's claim."); return; }
                String type = name.contains("Commission") ? "COMMISSION" : name.contains("Extension") ? "EXTENSION" : "TRANSIT";
                double offer = name.contains("Commission") ? 100 : name.contains("Extension") ? 150 : 50;
                String err = manager.createInfraRequest(p, type, ownerB.id(), offer,
                        BuildEngine.locRef(a), BuildEngine.locRef(b), "ROAD");
                p.sendMessage(err == null ? "§aRequest sent to " + ownerB.name() + " (offer escrowed)." : "§c" + err);
                openTransport(p);
            } else if (name.contains("route —")) {
                String id = idFromLore(clicked);
                if (id != null) { selectedRoute.put(p.getUniqueId(), id); openTransport(p); }
            } else if (name.contains("Cycle toll")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.cycleToll(p, route);
                    p.sendMessage(err == null ? "§aToll updated." : "§c" + err);
                }
                openTransport(p);
            } else if (name.contains("Convert to Subway")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.convertRoute(p, route);
                    p.sendMessage(err == null ? "§aConversion started — the tunnel stays open while builders work." : "§c" + err);
                }
                openTransport(p);
            } else if (name.contains("Commission ship:")) {
                String id = selectedRoute.get(p.getUniqueId());
                int tier = name.contains("Sloop") ? 0 : name.contains("Schooner") ? 1 : 2;
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    Location port = BuildEngine.parseLoc(String.valueOf(route.get("from")));
                    if (f != null && port != null) {
                        manager.build().startShipBuild(f, port, id, f.name() + " Ship", tier);
                        p.sendMessage("§aShip laid down — builders consume the bill from the material chest.");
                    }
                }
                openTransport(p);
            } else if (name.contains("Blockade this route") || name.contains("Lift blockade")) {
                String id = selectedRoute.get(p.getUniqueId());
                for (var route : manager.town().routes) if (String.valueOf(route.get("id")).equals(id)) {
                    String err = manager.blockadeRoute(p, route);
                    p.sendMessage(err == null ? "§aDone." : "§c" + err);
                }
                openTransport(p);
            }
            return;
        }
        if (title.endsWith("Prisoners")) {
            if (name.contains("War policy:")) { manager.setWarPolicy(p); p.sendMessage("§eWar policy: " + manager.warPolicyOf(p)); openPrisoners(p); return; }
            if (name.contains("Raise a JAIL")) {
                var f = factionOf(p);
                if (f == null) { p.sendMessage("§cJails belong to factions."); return; }
                var store = manager.town().storeFor(NpcManager.factionKey(f.id()));
                manager.build().startProject(f, "JAIL", p.getLocation(), store.getOrDefault("cancelMode", "stay"));
                p.sendMessage("§aJAIL project queued.");
                openPrisoners(p);
                return;
            }
            String id = idFromLore(clicked);
            if (id != null) {
                // Swap flow: if a swap is armed and this is a foreign prisoner, propose it.
                String armed = swapArm.get(p.getUniqueId());
                if (armed != null && !armed.equals(id)) {
                    NpcRecord mine = null, theirs = null;
                    for (NpcRecord r : manager.records()) {
                        if (r.id().toString().equals(armed)) mine = r;
                        if (r.id().toString().equals(id)) theirs = r;
                    }
                    if (mine != null && theirs != null) {
                        String err = manager.proposeSwap(p, mine, theirs);
                        p.sendMessage(err == null ? "§aSwap proposed." : "§c" + err);
                    }
                    swapArm.remove(p.getUniqueId());
                    openPrisoners(p);
                    return;
                }
                for (NpcRecord r : manager.records()) if (r.id().toString().equals(id)) { openPrisonerDetail(p, r); return; }
            }
            return;
        }
        if (title.endsWith("Prisoner Detail")) {
            NpcRecord r = null;
            for (NpcRecord rec : manager.records()) if (rec.id().equals(selectedNpc.get(p.getUniqueId()))) r = rec;
            if (r == null) { openPrisoners(p); return; }
            if (name.contains("Toggle work")) { String err = manager.togglePrisonerWork(p, r); p.sendMessage(err == null ? "§aWork assignment toggled." : "§c" + err); }
            else if (name.contains("Release (goodwill)")) { String err = manager.releasePrisonerBy(p, r); p.sendMessage(err == null ? "§aReleased." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("EXECUTE")) { String err = manager.executePrisoner(p, r); executeArm.remove(p.getUniqueId()); p.sendMessage(err == null ? "§cDone. The ledger remembers." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("Execute prisoner")) { executeArm.put(p.getUniqueId(), r.id().toString()); openPrisonerDetail(p, r); return; }
            else if (name.contains("Make thrall")) { String err = manager.makeThrall(p, r); p.sendMessage(err == null ? "§aThrall taken." : "§c" + err); }
            else if (name.contains("Propose swap")) { swapArm.put(p.getUniqueId(), r.id().toString()); p.sendMessage("§eNow click one of THEIR prisoners in the list."); openPrisoners(p); return; }
            else if (name.contains("Accept swap")) { String err = manager.acceptSwap(p, r); p.sendMessage(err == null ? "§aExchange completed." : "§c" + err); openPrisoners(p); return; }
            else if (name.contains("Pay ransom")) { String err = manager.payRansom(p, r); p.sendMessage(err == null ? "§aRansomed — they walk home." : "§c" + err); openPrisoners(p); return; }
            else return;
            openPrisonerDetail(p, r);
            return;
        }
        if (title.endsWith("Family")) {
            if (name.contains("Memorials")) openMemorials(p);
            else if (name.contains("Marry a citizen")) openMarry(p);
            return;
        }
        if (title.endsWith("Marry")) {
            if (name.startsWith("§ePropose: ")) {
                String cname = name.substring("§ePropose: ".length()).trim();
                String err = manager.marry(p, cname);
                p.sendMessage(err == null ? "§aMarried! Your spouse keeps their life and work; children may follow." : "§c" + err);
                if (err == null) openFamily(p); else openMarry(p);
            }
            return;
        }
        if (title.endsWith("Requests & Shadow")) {
            if (name.contains("Approve request")) {
                String err = manager.resolveInfraRequest(p, selectedInfra.get(p.getUniqueId()), true);
                p.sendMessage(err == null ? "§aApproved." : "§c" + err);
                selectedInfra.remove(p.getUniqueId());
                openRequests(p);
                return;
            }
            if (name.contains("Deny request")) {
                String err = manager.resolveInfraRequest(p, selectedInfra.get(p.getUniqueId()), false);
                p.sendMessage(err == null ? "§aDenied — escrow refunded." : "§c" + err);
                selectedInfra.remove(p.getUniqueId());
                openRequests(p);
                return;
            }
            String id = idFromLore(clicked);
            if (id != null) {
                if (clicked.getType() == Material.MAP) { selectedInfra.put(p.getUniqueId(), id); openRequests(p); return; }
                boolean shadow = clicked.getType() == Material.COAL;
                String err = manager.claimRequest(p, id, shadow);
                p.sendMessage(err == null ? "§aDelivered — reward paid." : "§e" + err);
                openRequests(p);
            }
            return;
        }
        if (title.endsWith("Health & Plague")) {
            var f = factionOf(p);
            String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
            Map<String, Object> st = manager.town().plague.get(key);
            if (st != null && name.contains("Quarantine:")) {
                st.put("quarantine", !Boolean.TRUE.equals(st.get("quarantine")));
                manager.save();
                openHealth(p);
            } else if (st != null && name.contains("Care priority:")) {
                st.put("care", !Boolean.TRUE.equals(st.get("care")));
                manager.save();
                openHealth(p);
            }
            return;
        }
        if (title.endsWith("Stores")) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
            var store = manager.town().storeFor(key);
            if (name.contains("Material chest") || name.contains("Food chest")) {
                Block target = p.getTargetBlockExact(6);
                if (target != null && target.getState() instanceof org.bukkit.block.Chest) {
                    store.put(name.contains("Material") ? "material" : "food", BuildEngine.locRef(target.getLocation()));
                    p.sendMessage("§aDesignated.");
                } else p.sendMessage("§cLook at a chest first.");
            } else if (name.contains("Mark build plot")) {
                store.put("plot", BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aBuild plot marked here. Projects auto-start when tier + materials allow.");
                if (f != null) manager.build().checkAutoStart(f, manager.tierOf(f.id()), manager.industriesOfFaction(f.id()));
            } else if (name.contains("Prison point")) {
                store.put("prison", BuildEngine.locRef(p.getLocation()));
                p.sendMessage("§aPrison point set — captives will be held here.");
            } else if (name.contains("Toggle cancel mode")) {
                String cur = store.getOrDefault("cancelMode", "stay");
                store.put("cancelMode", cur.equals("stay") ? "dismantle" : "stay");
                p.sendMessage("§eCancel mode: " + store.get("cancelMode"));
            } else return;
            manager.save();
            openStores(p);
            return;
        }
    }

    // ------------------------------------------------------------ v1.1 panels

    private final Map<UUID, Location> markA = new HashMap<>();
    private final Map<UUID, Location> markB = new HashMap<>();
    private final Map<UUID, String> selectedRoute = new HashMap<>();
    private final Map<UUID, String> swapArm = new HashMap<>();
    private final Map<UUID, String> executeArm = new HashMap<>();
    private final Map<UUID, String> selectedInfra = new HashMap<>();

    /** Director panel (Phase 9, SS25.7/SS25.12): mandate, posture, briefing, log, claim queue — full parity with /npc director. */
    public void openDirector(Player p) {
        var f = factionOf(p);
        Inventory i = inv("Director", 54);
        if (f == null) {
            i.setItem(4, item(Material.BARRIER, "§cNo faction", "§7Directors serve factions."));
            i.setItem(49, item(Material.ARROW, "§7Back"));
            p.openInventory(i);
            return;
        }
        var lines = manager.directorPanelLines(f);
        int slot = 0;
        for (String line : lines) {
            if (slot >= 36) break;
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        boolean npc = manager.phase9().isNpcFaction(f.id().toString());
        if (!npc) {
            var e = manager.phase9().directorFor(f.id().toString());
            i.setItem(45, item(Material.LECTERN, "§eMandate: " + e.mandate, "§7Leader only — click to cycle OFF → ADVISOR → STEWARD → VICEROY"));
            i.setItem(46, item(Material.COMPASS, "§ePosture: " + e.posture, "§7Leader only — click to cycle MAINTAIN → GROW → CONSOLIDATE"));
            i.setItem(47, item(Material.MAP, "§eApprove claim (" + e.claimQueue.size() + " queued)", "§7Leader only — the ONLY way a queued claim is bought"));
            i.setItem(48, item(Material.BARRIER, "§eUndo last Director action", "§7Leader only — cancels an open contract (escrow refunded), a queued claim, or an active queued project"));
            i.setItem(50, item(Material.EMERALD, "§eApprove state company", "§7Leader one-click approval of the advisor proposal (SS25.8)"));
            i.setItem(51, item(Material.GRASS_BLOCK, "§eAuto-plot: " + (e.autoPlot ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment) — VICEROY only: the Director picks a plot inside ALREADY-OWNED claims passing the planner checks. NEVER claims land, NEVER touches player blocks. Click to toggle"));
            i.setItem(52, item(Material.WRITABLE_BOOK, "§eAuto-plan: " + (e.autoPlan ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment) — VICEROY only: auto-approves STOCK government templates in queue order. Custom blueprints still need leader approval. Click to toggle"));
            i.setItem(53, item(Material.CHEST, "§eAuto-chest: " + (e.autoChest ? "ON" : "OFF"), "§7Leader opt-in (§25.7 amendment extension) — VICEROY only: designates an EXISTING chest inside ALREADY-OWNED claims as a missing food/material store. NEVER places a chest, NEVER overrides a designation. Click to toggle"));
            i.setItem(44, item(Material.IRON_SHOVEL, "§eTerraform: " + (e.terraform ? "ON" : "OFF"), "§7Leader switch (§35) — default ON: at project starts, builders fell trees and level terrain SLIGHTLY (config cap) inside ALREADY-OWNED claims only. Player builds are protected three ways (placed-block registry + seed-diff + tree rule) and are NEVER touched. Click to toggle"));
            i.setItem(43, item(Material.CLOCK, "§eAway-work: " + (e.awayWork ? "ON" : "OFF"), "§7Leader switch (§37) — default ON: at the daily cycle, NPCs nobody watched work today are SIMULATED — production roles yield into their output chest, builders advance faction projects under a daily block budget. Live work always wins: nobody works twice. Click to toggle"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** NPC-faction overview (Phase 9): seeded factions, stage, population — parity with /npc factions. */
    public void openFactions(Player p) {
        Inventory i = inv("NPC Factions", 54);
        int slot = 0;
        for (String line : manager.npcFactionOverviewLines()) {
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.MAP, "§e" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, String> ideologyTarget = new HashMap<>();

    /** Politics page (Phase 9 wave 2): standing (full math) + politics lines + officer/leader actions — parity with /npc standing + /npc politics. */
    public void openPolitics(Player p) {
        Inventory i = inv("Politics", 54);
        List<String> lines = new ArrayList<>();
        var f = factionOf(p);
        if (f != null && manager.phase9().isNpcFaction(f.id().toString())) lines.addAll(manager.standingLines(p));
        lines.addAll(manager.politicsLines(p));
        int slot = 0;
        for (String line : lines) {
            if (slot >= 36) break;
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        i.setItem(45, item(Material.BARRIER, "§eAbdicate (graduated leader)", "§7Formal abdication: Director resumes control,", "§7existing land is never stripped (§25.5)"));
        i.setItem(46, item(Material.IRON_SWORD, "§ePropose WAR (officers)", "§7Officers PROPOSE wars — they cannot declare (§25.3)"));
        i.setItem(47, item(Material.EMERALD, "§ePropose ALLIANCE (officers)", "§7Feeds the Director's daily diplomacy (§25.9)"));
        i.setItem(48, item(Material.PAPER, "§eOpen Ballots", "§7Your faction's open votes (§25.10)"));
        i.setItem(50, item(Material.COMPASS, "§eOpen Ideology", "§7Sympathy, movements, campaigns, defenses (§26)"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Ballots page (§25.10): every open ballot with one button per option — parity with /npc vote. */
    public void openBallots(Player p) {
        Inventory i = inv("Ballots", 54);
        var f = factionOf(p);
        int slot = 0;
        if (f == null || !manager.phase9().isNpcFaction(f.id().toString())) {
            i.setItem(4, item(Material.BARRIER, "§cNo NPC-faction ballots", "§7Ballots belong to members of NPC factions (§25.10)."));
        } else {
            for (String line : manager.ballotLines(p)) {
                if (slot >= 27) break;
                i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
            }
            slot = 27;
            for (var b : manager.phase9().openBallots(f.id().toString())) {
                for (String opt : b.options) {
                    if (slot >= 45) break;
                    ItemStack it = item(Material.PAPER, "§eVote: " + opt,
                            "§7" + b.kind + ": " + (b.question.length() > 40 ? b.question.substring(0, 40) : b.question),
                            "§7Your current ballot: " + b.playerBallots.getOrDefault(p.getUniqueId().toString(), "(abstaining)"),
                            "§8ballot:" + b.id);
                    i.setItem(slot++, it);
                }
            }
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Ideology page (§26): own sympathy exact / foreign public-only, target picker, campaign + defense buttons — parity with /npc ideology. */
    public void openIdeology(Player p) {
        Inventory i = inv("Ideology", 54);
        String tid = ideologyTarget.get(p.getUniqueId());
        String targetName = null;
        if (tid != null && manager.factions().available())
            for (var o : manager.factions().allFactions()) if (o.id().toString().equals(tid)) targetName = o.name();
        List<String> lines = manager.ideologyLines(p, targetName);
        int slot = 0;
        for (String line : lines) {
            if (slot >= 27) break;
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        slot = 27;
        if (manager.factions().available()) {
            for (var o : manager.factions().allFactions()) {
                if (slot >= 36) break;
                ItemStack it = item(Material.MAP, "§eTarget: " + o.name(),
                        "§7" + o.governmentId() + " — click to target campaigns / view",
                        "§8id:" + o.id());
                i.setItem(slot++, it);
            }
        }
        i.setItem(45, item(Material.WRITTEN_BOOK, "§eStart campaign", "§7Toward the targeted faction, pushing YOUR government;", "§7needs a channel; cost scales with target population + distance"));
        i.setItem(46, item(Material.BARRIER, "§eStop campaign", "§7Ends your campaign toward the targeted faction"));
        i.setItem(47, item(Material.SHIELD, "§eCounter-propaganda +10/day", "§7Treasury-funded drift war against incoming pressure"));
        i.setItem(48, item(Material.IRON_BARS, "§eBorder controls (toggle)", "§7Cuts people vectors — and costs trade"));
        i.setItem(50, item(Material.TNT, "§ePurge movement", "§7A Dread action: sympathy drops fast; grievance + migration-out spike"));
        i.setItem(51, item(Material.PAPER, "§eCensorship (toggle)", "§7Cheap/strong for Fascist/Junta/Theocracy;", "§7Republics pay a LIBERTY COST: citizen strike risk rises"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private final Map<UUID, String> spyTarget = new HashMap<>();
    private final Map<UUID, String> spyAgent = new HashMap<>();

    /** Espionage page (§25.11): agents, banded reports, plant/recall, mission cycling, report pull, sweep funding — parity with /npc spy. */
    public void openEspionage(Player p) {
        Inventory i = inv("Espionage", 54);
        List<String> lines = manager.espionageLines(p);
        int slot = 0;
        for (String line : lines) {
            if (slot >= 18) break;
            i.setItem(slot++, item(Material.PAPER, "§f" + (line.length() > 48 ? line.substring(0, 48) : line), "§7" + line));
        }
        slot = 18;
        var f = factionOf(p);
        if (f != null) {
            for (NpcRecord a : manager.agentsOf(f.id())) {
                if (slot >= 27) break;
                ItemStack it = item(Material.PLAYER_HEAD, "§eAgent: " + a.name(),
                        "§7Access " + manager.accessOf(a) + " · mission " + (a.coverMission().isBlank() ? "OBSERVE" : a.coverMission()),
                        "§7Click to select for mission cycling / recall",
                        "§8agent:" + a.name());
                i.setItem(slot++, it);
            }
        }
        slot = 27;
        if (manager.factions().available()) {
            for (var o : manager.factions().allFactions()) {
                if (slot >= 36) break;
                ItemStack it = item(Material.MAP, "§eTarget: " + o.name(),
                        "§7" + o.governmentId() + " — click to target plant / report pull",
                        "§8id:" + o.id());
                i.setItem(slot++, it);
            }
        }
        i.setItem(45, item(Material.SPYGLASS, "§ePlant selected citizen", "§7Select a citizen in the Citizens page first,", "§7pick a target above, then plant — they move in and live there"));
        i.setItem(46, item(Material.BARRIER, "§eRecall selected agent", "§7Ends the selected agent's cover and brings them home"));
        i.setItem(47, item(Material.WRITTEN_BOOK, "§eCycle mission (selected agent)", "§7OBSERVE → STEAL FUNDS → STEAL DOCUMENTS → SABOTAGE → BOOST", "§7There is NO assassination mission (§25.11)"));
        i.setItem(48, item(Material.PAPER, "§ePull report (target)", "§7Full report set from your deepest agent there (cooldown applies)"));
        i.setItem(50, item(Material.SHIELD, "§eFund sweeps +25/day", "§7Counter-intelligence in YOUR faction: catch chance scales", "§7with guards/investigators (Technocracy/Fascist bonuses apply)"));
        i.setItem(51, item(Material.BARRIER, "§eStop sweeps", "§7Sweep funding to zero"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private FactionsHook.FactionInfo factionOf(Player p) {
        return manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
    }

    private static String idFromLore(ItemStack it) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String line : it.getItemMeta().getLore()) if (line.startsWith("§8id:")) return line.substring(5);
        return null;
    }

    // ------------------------------------------------------------ transport

    public void openTransport(Player p) {
        Inventory i = inv("Transport & Tolls", 54);
        var f = factionOf(p);
        i.setItem(0, item(Material.COMPASS, "§eMark point A", "§7Sets A at your position"));
        i.setItem(1, item(Material.COMPASS, "§eMark point B", "§7Sets B at your position"));
        Location a = markA.get(p.getUniqueId()), b = markB.get(p.getUniqueId());
        i.setItem(2, item(Material.PAPER, "§eMarks",
                "§7A: " + (a == null ? "not set" : a.getBlockX() + "," + a.getBlockZ()),
                "§7B: " + (b == null ? "not set" : b.getBlockX() + "," + b.getBlockZ())));
        if (f != null && a != null && b != null) {
            i.setItem(3, item(Material.DIRT_PATH, "§eBuild: Road", "§7Surface road A → B (builders lay it)"));
            i.setItem(4, item(Material.OAK_PLANKS, "§eBuild: Bridge", "§7Wooden bridge A → B with pylons"));
            i.setItem(5, item(Material.STONE, "§eBuild: Tunnel", "§7Real excavation; stops on lava/water"));
            i.setItem(6, item(Material.RAIL, "§eBuild: Subway", "§7Tunnel + rails (the upgrade path)"));
            i.setItem(7, item(Material.OAK_BOAT, "§eBuild: Sea route", "§7Needs a PORT at both ends; commission a ship after"));
            var ownerB = manager.factions().claimOwnerAt(b);
            if (ownerB != null && !ownerB.id().equals(f.id())) {
                i.setItem(8, item(Material.WRITABLE_BOOK, "§eRequest: Commission (100)",
                        "§7Ask " + ownerB.name() + " to let you build on their land"));
                i.setItem(9, item(Material.WRITABLE_BOOK, "§eRequest: Extension (150)",
                        "§7Pay " + ownerB.name() + " to extend their network to you"));
                i.setItem(10, item(Material.WRITABLE_BOOK, "§eRequest: Transit (50)",
                        "§7Ask " + ownerB.name() + " for ally toll rates on their routes"));
            }
        }
        if (f != null) {
            i.setItem(11, item(Material.BRICKS, "§eBuild PORT here", "§7Ports anchor sea routes (town building set)"));
            int slot = 18;
            for (Map<String, Object> route : manager.town().routes) {
                if (slot >= 45) break;
                String mode = String.valueOf(route.get("mode"));
                Material icon = switch (mode) {
                    case "BRIDGE" -> Material.OAK_PLANKS; case "TUNNEL" -> Material.STONE;
                    case "SUBWAY" -> Material.RAIL; case "SHIP" -> Material.OAK_BOAT; default -> Material.DIRT_PATH;
                };
                int grade = Math.max(0, 3 - ((Number) route.getOrDefault("decayStage", 0)).intValue());
                double toll = ((Number) route.getOrDefault("tollRate", -1.0)).doubleValue();
                boolean mine = f.id().toString().equals(String.valueOf(route.get("faction-id")));
                i.setItem(slot++, item(icon, "§e" + mode + " route — " + route.get("faction-name"),
                        "§7State: " + route.get("state") + " · Grade: " + grade + "/3",
                        "§7Toll: " + (toll < 0 ? "default (half cap)" : String.valueOf((long) toll)) + (mine ? " (yours)" : ""),
                        "§8id:" + route.get("id"),
                        "§7Click to select for actions"));
            }
            String sel = selectedRoute.get(p.getUniqueId());
            if (sel != null) {
                for (Map<String, Object> route : manager.town().routes) {
                    if (!sel.equals(String.valueOf(route.get("id")))) continue;
                    boolean mine = f.id().toString().equals(String.valueOf(route.get("faction-id")));
                    if (mine) {
                        i.setItem(45, item(Material.GOLD_INGOT, "§eCycle toll", "§7Step the toll: default → 0 → 25% → 50% → 75% → cap"));
                        if ("TUNNEL".equals(String.valueOf(route.get("mode")))) {
                            i.setItem(46, item(Material.RAIL, "§eConvert to Subway", "§7Upgrade: pay the difference bill (rails + finishing)"));
                        }
                        if ("NEEDS_SHIP".equals(String.valueOf(route.get("state")))) {
                            i.setItem(47, item(Material.OAK_BOAT, "§eCommission ship: Sloop", "§7Tier 0 — bill from the material chest"));
                            i.setItem(48, item(Material.OAK_BOAT, "§eCommission ship: Schooner", "§7Tier 1 — bigger hull, more cargo"));
                            i.setItem(50, item(Material.OAK_BOAT, "§eCommission ship: Galleon", "§7Tier 2 — the big one"));
                        }
                        if ("BLOCKADED".equals(String.valueOf(route.get("state")))) {
                            i.setItem(51, item(Material.SHIELD, "§eLift blockade (yours)", "§7Reopen your route"));
                        }
                    } else if ("SHIP".equals(String.valueOf(route.get("mode")))) {
                        i.setItem(45, item(Material.TNT, "§eBlockade this route", "§7War act: their caravans don't sail (needs declared war)"));
                    }
                }
            }
        }
        i.setItem(53, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ prisoners

    public void openPrisoners(Player p) {
        Inventory i = inv("Prisoners", 54);
        i.setItem(0, item(Material.IRON_SWORD, "§eWar policy: " + manager.warPolicyOf(p),
                "§7Click to toggle CAPTURE / KILL for your faction's war takings"));
        i.setItem(1, item(Material.BRICKS, "§eRaise a JAIL here", "§7Town building: cells for domestic sentences (stockade point in Stores)"));
        int slot = 9;
        for (NpcRecord r : manager.records()) {
            Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
            if (entry == null) continue;
            boolean held = manager.isHolder(p, entry);
            boolean mine = manager.isOriginSide(p, r);
            if (!held && !mine) continue;
            if (slot >= 45) break;
            i.setItem(slot++, item(Material.IRON_BARS, "§e" + r.name(),
                    "§7" + (held ? "Held by you" : "Yours, held abroad") + " · " + r.role()
                            + (Boolean.TRUE.equals(entry.get("thrall")) ? " · THRALL" : "")
                            + (Boolean.TRUE.equals(entry.get("domestic")) ? " · domestic jail" : ""),
                    "§7Ransom: " + (long) manager.ransomPrice(r, entry) + " · Labor credit: "
                            + (long) ((Number) entry.getOrDefault("laborCredit", 0.0)).doubleValue(),
                    "§8id:" + r.id(),
                    "§7Click for actions"));
        }
        if (slot == 9) i.setItem(22, item(Material.PAPER, "§7No prisoners", "§7Captures happen in declared wars (policy: CAPTURE)"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openPrisonerDetail(Player p, NpcRecord r) {
        Map<String, Object> entry = manager.town().prisoners.get(r.id().toString());
        if (entry == null) { openPrisoners(p); return; }
        selectedNpc.put(p.getUniqueId(), r.id());
        Inventory i = inv("Prisoner Detail", 27);
        boolean held = manager.isHolder(p, entry);
        boolean mine = manager.isOriginSide(p, r);
        i.setItem(4, item(Material.IRON_BARS, "§e" + r.name(),
                "§7Role " + r.role() + " · level " + r.level() + " · health " + (long) r.health(),
                "§7Faith: " + (manager.faithOfRecord(r).isBlank() ? "none" : manager.faithOfRecord(r)),
                "§7Ransom: " + (long) manager.ransomPrice(r, entry)));
        int slot = 9;
        if (held) {
            i.setItem(slot++, item(Material.IRON_PICKAXE, "§eToggle work", "§7Working prisoners earn labor credit against ransom"));
            i.setItem(slot++, item(Material.LANTERN, "§eRelease (goodwill)", "§7Frees them; eases one grievance"));
            String armed = executeArm.get(p.getUniqueId());
            i.setItem(slot++, item(Material.WITHER_SKELETON_SKULL,
                    r.id().toString().equals(armed) ? "§cEXECUTE — click again to confirm" : "§cExecute prisoner",
                    "§7The worst atrocity class: +2 infamy, full reparation"));
            var hf = factionOf(p);
            if (hf != null && "warband".equalsIgnoreCase(hf.governmentId()) && !Boolean.TRUE.equals(entry.get("thrall"))) {
                i.setItem(slot++, item(Material.IRON_BARS, "§eMake thrall", "§7Warband law: no ransom, harder escape"));
            }
            String swap = swapArm.get(p.getUniqueId());
            if (swap == null) {
                i.setItem(slot++, item(Material.COMPARATOR, "§ePropose swap", "§7Then click one of THEIR prisoners in the list"));
            }
            for (Map<String, Object> other : manager.town().prisoners.values()) {
                if (r.id().toString().equals(String.valueOf(other.get("swapWith")))) {
                    i.setItem(slot++, item(Material.EMERALD, "§eAccept swap", "§7A holder proposed exchanging for this prisoner"));
                }
            }
        }
        if (mine && !held) {
            i.setItem(slot++, item(Material.GOLD_INGOT, "§ePay ransom " + (long) manager.ransomPrice(r, entry),
                    "§7Transfer to the holder; they walk home"));
        }
        i.setItem(22, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ family

    public void openFamily(Player p) {
        Inventory i = inv("Family", 54);
        int slot = 0;
        Set<String> shown = new HashSet<>();
        for (NpcRecord r : visibleTo(p)) {
            if (slot >= 45) break;
            String partner = r.partnerId();
            if (partner.isBlank() || shown.contains(r.id().toString())) continue;
            NpcRecord b = null;
            for (NpcRecord o : manager.records()) if (o.id().toString().equals(partner)) b = o;
            if (b == null) continue;
            shown.add(r.id().toString());
            shown.add(b.id().toString());
            int kids = 0;
            for (NpcRecord o : manager.records()) {
                if (r.id().toString().equals(o.parentA()) || r.id().toString().equals(o.parentB())) kids++;
            }
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§e" + r.name() + " & " + b.name(),
                    "§7Children: " + kids,
                    "§7Ages " + r.ageDays() + " / " + b.ageDays() + " days · health "
                            + (long) r.health() + " / " + (long) b.health()));
        }
        int elders = 0, children = 0;
        for (NpcRecord r : visibleTo(p)) {
            if (manager.isChild(r)) children++;
            if (manager.isElder(r)) elders++;
        }
        i.setItem(45, item(Material.PAPER, "§eHousehold summary",
                "§7Children: " + children + " · Elders (retired, pensioned): " + elders,
                "§7Children inherit trait/faith/ideology blends; the dead's purses go to children first"));
        i.setItem(46, item(Material.POPPY, "§eMemorials", "§7The dead and their purse waterfalls (also in Town & Roads)"));
        {
            var spouse = manager.spouseOf(p.getUniqueId());
            var heir = manager.designatedHeirOf(p.getUniqueId());
            i.setItem(47, item(Material.GOLDEN_APPLE, "§eYour household",
                    "§7Spouse: " + (spouse == null ? "none" : spouse.name()),
                    "§7Designated heir: " + (heir == null ? "none" : heir.name()),
                    "§7Designate with /npc heir <name> — your lineage children are eligible"));
            i.setItem(48, item(Material.RED_BED, "§eMarry a citizen", "§7Propose to any adult unmarried NPC — any role, any faction",
                    "§7They keep their job and become an Ambassador"));
            var myLine = manager.dynastyLineForPlayer(p);
            java.util.List<String> lineLore = new java.util.ArrayList<>();
            lineLore.add("§7Your house's order under your government's rules (live):");
            int ln = 1;
            for (String id : myLine) { if (ln > 5) break; var rr = manager.recordById(id); lineLore.add("§7" + (ln++) + ". §f" + (rr == null ? id : rr.name())); }
            if (myLine.isEmpty()) lineLore.add("§7No line members yet — marry, and children follow.");
            String spouseName = manager.playerSpouseName(p.getUniqueId());
            if (!spouseName.isBlank()) lineLore.add("§7Married to player: §f" + spouseName);
            i.setItem(49, item(Material.WRITABLE_BOOK, "§eDynasty & Line", lineLore.toArray(new String[0])));
            int pending = manager.town().marriageTransfers.size();
            i.setItem(50, item(Material.OAK_DOOR, "§eMarriage transfers", "§7Foreign spouses awaiting leader permission: §f" + pending,
                    "§7/npc transfers approve <name> (leader)"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    /** Marriage proposals (INTERFACE LAW: the GUI door for /npc marry). */
    public void openMarry(Player p) {
        Inventory i = inv("Marry", 54);
        int slot = 0;
        for (NpcRecord r : visibleTo(p)) {
            if (slot >= 45) break;
            if (r.kind() != com.argutus.npcs.model.NpcKind.CITIZEN) continue;
            if (!r.partnerId().isBlank() || manager.isChild(r) || manager.isElder(r)) continue;
            if (r.state() != com.argutus.npcs.model.NpcState.ACTIVE) continue;
            i.setItem(slot++, item(Material.PLAYER_HEAD, "§ePropose: " + r.name(),
                    "§7" + r.race() + " · " + r.role() + " · health " + (long) r.health(),
                    "§7Acceptance rises with a content, paid, healthy citizenry",
                    "§fid:" + r.id()));
        }
        if (slot == 0) i.setItem(22, item(Material.PAPER, "§7No eligible citizens", "§7Adult unmarried citizens of your faction appear here."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ requests & shadow board

    public void openRequests(Player p) {
        Inventory i = inv("Requests & Shadow", 54);
        int slot = 0;
        for (Map<String, Object> q : manager.town().citizenRequests) {
            if (slot >= 21) break;
            i.setItem(slot++, item(Material.WRITABLE_BOOK, "§e" + q.get("name") + ("PILGRIMAGE".equals(String.valueOf(q.get("kind"))) ? " seeks PILGRIMAGE to " + q.get("site") : " wants " + q.get("item")),
                    "§7Deliver " + q.get("qty") + " x " + q.get("item") + " from your inventory",
                    "§7Reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue() + " (escrowed from their purse)",
                    "§8id:" + q.get("id")));
        }
        for (Map<String, Object> q : manager.town().shadowBoard) {
            if (slot >= 21) break;
            i.setItem(slot++, item(Material.COAL, "§8Anonymous wants " + q.get("item"),
                    "§7Deliver " + q.get("qty") + " x " + q.get("item"),
                    "§cNo escrow protection: the poster may short-pay (scam risk)",
                    "§7Posted reward " + (long) ((Number) q.getOrDefault("reward", 0.0)).doubleValue(),
                    "§8id:" + q.get("id")));
        }
        int islot = 27;
        var f = factionOf(p);
        for (Map<String, Object> q : manager.town().infRequests) {
            if (islot >= 45) break;
            boolean incoming = f != null && f.id().toString().equals(String.valueOf(q.get("target")));
            boolean outgoing = f != null && f.id().toString().equals(String.valueOf(q.get("requester")));
            if (!incoming && !outgoing) continue;
            i.setItem(islot++, item(Material.MAP, "§e" + q.get("type") + " — " + q.get("state"),
                    "§7" + (incoming ? "Incoming (click to select, then decide below)" : "Outgoing"),
                    "§7Offer: " + (long) ((Number) q.getOrDefault("offer", 0.0)).doubleValue(),
                    "§8id:" + q.get("id")));
        }
        String sel = selectedInfra.get(p.getUniqueId());
        if (sel != null && f != null) {
            i.setItem(45, item(Material.EMERALD, "§eApprove request", "§7Offer transfers; COMMISSION/EXTENSION builds start"));
            i.setItem(46, item(Material.BARRIER, "§eDeny request", "§7Escrow refunds to the requester"));
        }
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ Great Projects (§30 labor view)

    private final Map<UUID, String> selectedProject = new HashMap<>();

    /** Projects panel (INTERFACE LAW twin of /npc project): list, propose types, approve/pause/resume/abandon/demolish. */
    public void openProjects(Player p) {
        Inventory i = inv("Great Projects", 54);
        var f = factionOf(p);
        int slot = 0;
        if (f != null) {
            for (var rec : manager.projects().ofFaction(f.id())) {
                if (slot >= 18) break;
                var lore = new java.util.ArrayList<String>();
                for (String l : manager.projectLines(f.id())) if (l.contains(rec.id.substring(0, 8))) lore.add("§7" + l);
                lore.add("§8id:" + rec.id);
                i.setItem(slot++, item(Material.BRICKS, "§e" + rec.type + " [" + rec.state + "]", lore.toArray(new String[0])));
            }
            // Propose row: one button per type (draft; leader approval is its own button/command).
            String[] types = {"ROAD", "WALLS", "CATHEDRAL", "HARBOR", "AQUEDUCT_GRANARY", "HALL", "GREAT_WORK"};
            int tslot = 27;
            for (String t : types) i.setItem(tslot++, item(Material.PAPER, "§ePropose: " + t, "§7Creates a DRAFT at your designated plot (§30.3)", "§7Bill preview + approval live on /npc project"));
            String sel = selectedProject.get(p.getUniqueId());
            if (sel != null) {
                i.setItem(45, item(Material.EMERALD, "§eApprove selected", "§7Leader act; joint = every partner leader (R22); cathedral needs Faith settled (R24)"));
                i.setItem(46, item(Material.CLOCK, "§ePause/Resume selected", "§7Toggles pause — a paused project does not decay (§30.5)"));
                i.setItem(47, item(Material.BARRIER, "§eAbandon selected", "§7What stands, stands — a partial ruin (§30.8)"));
                i.setItem(48, item(Material.TNT, "§eDemolish selected", "§7Ruins/completed only; salvage returns per §30.8"));
            }
        } else i.setItem(4, item(Material.PAPER, "§eGreat Projects are faction works."));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    // ------------------------------------------------------------ health & plague

    public void openHealth(Player p) {
        Inventory i = inv("Health & Plague", 54);
        var f = factionOf(p);
        String key = f != null ? NpcManager.factionKey(f.id()) : NpcManager.playerKey(p.getUniqueId());
        List<NpcRecord> group = new ArrayList<>();
        for (NpcRecord r : visibleTo(p)) if (key.equals(manager.ownerKeyOf(r))) group.add(r);
        double avg = group.stream().mapToDouble(NpcRecord::health).average().orElse(0);
        long sick = group.stream().filter(NpcRecord::sick).count();
        long healers = group.stream().filter(r -> r.role() == NpcRole.HEALER).count();
        long priests = group.stream().filter(r -> r.role() == NpcRole.PRIEST).count();
        Map<String, Object> st = manager.town().plague.get(key);
        boolean active = st != null && Boolean.TRUE.equals(st.get("active"));
        i.setItem(4, item(Material.SPLASH_POTION, "§eTown health",
                "§7Average health: " + (long) avg + " / 100",
                "§7Sick: " + sick + " · Healers: " + healers + " · Priests: " + priests,
                active ? "§cPLAGUE ACTIVE in your town" : "§7No active outbreak",
                "§7Government baseline shapes health (see the guide)"));
        if (active) {
            boolean quar = Boolean.TRUE.equals(st.get("quarantine"));
            boolean care = Boolean.TRUE.equals(st.get("care"));
            i.setItem(11, item(Material.IRON_BARS, "§eQuarantine: " + (quar ? "ON" : "OFF"),
                    "§7Slows spread x0.25; closes transit/migration while on"));
            i.setItem(13, item(Material.GOLD_INGOT, "§eCare priority: " + (care ? "ON" : "OFF"),
                    "§7Treasury pays per sick citizen per day; outcomes improve"));
        }
        String warn = manager.foodWarning(f);
        if (warn != null) i.setItem(22, item(Material.WHEAT, "§c" + warn));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

}
