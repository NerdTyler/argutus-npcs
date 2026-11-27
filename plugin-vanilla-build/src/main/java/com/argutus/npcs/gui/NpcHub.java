package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.logic.DreadMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.OwnerType;
import org.bukkit.Bukkit;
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
    private final Map<UUID, String> pendingHire = new HashMap<>(); // player -> "KIND:ROLE"
    private final Map<UUID, UUID> selectedNpc = new HashMap<>();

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
        Inventory i = inv("Hub", 27);
        i.setItem(10, item(Material.IRON_PICKAXE, "§eMy Workers", "§7Hire, assign and manage workers"));
        i.setItem(12, item(Material.EMERALD, "§eCitizens", "§7Residents and service desks"));
        i.setItem(14, item(Material.WRITTEN_BOOK, "§eHire", "§7Bring in a new citizen or worker"));
        i.setItem(16, item(Material.GOLD_INGOT, "§ePayroll", "§7Daily wages, purses and costs"));
        i.setItem(19, item(Material.PAPER, "§eGazette", "§7Your faction's bulletin — on demand only"));
        i.setItem(21, item(Material.NAME_TAG, "§eStanding", "§7Infamy, outlaws, Dread, pull score"));
        i.setItem(23, item(Material.BRICKS, "§eTown & Roads", "§7Tier, projects, approvals, memorials"));
        i.setItem(25, item(Material.CHEST, "§eStores", "§7Designate material/food chests, plots, beds"));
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
        i.setItem(4, item(Material.PLAYER_HEAD, "§e" + r.name(),
                "§7" + r.race() + " · " + r.role().name() + " · " + r.trait() + " · level " + r.level(),
                "§7State " + r.state().name() + " · purse " + (long) r.purseBalance()));
        i.setItem(10, item(Material.RED_BED, "§eAssign bed here", "§7Sets this NPC's bed to your position"));
        i.setItem(12, item(Material.COMPASS, "§eSet work zone here", "§7Bounded work area centre = your position"));
        i.setItem(14, item(Material.CHEST, "§eSet output chest", "§7Look at a chest, then click"));
        i.setItem(16, item(Material.ENDER_PEARL, "§eRecall to me", "§7Teleport the NPC to you and re-anchor"));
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

    private void openStores(Player p) {
        Inventory i = inv("Stores", 27);
        i.setItem(10, item(Material.CHEST, "§eMaterial chest", "§7Look at a chest and click — building + worker output"));
        i.setItem(12, item(Material.BREAD, "§eFood chest", "§7Look at a chest and click — daily food draw"));
        i.setItem(14, item(Material.GRASS_BLOCK, "§eMark build plot here", "§7Town projects start at your position"));
        i.setItem(16, item(Material.LEVER, "§eToggle cancel mode", "§7stay = cancelled projects remain; dismantle = blocks removed"));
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
            return;
        }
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
}
