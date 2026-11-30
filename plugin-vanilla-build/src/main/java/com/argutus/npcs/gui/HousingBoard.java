package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.logic.GuiSteps;
import com.argutus.npcs.store.PropertyData;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * §52 (1.5.15) HOUSING BOARD — the chest-GUI face of the property
 * market (BOTH-CONTROLS RULE: this GUI is primary, /property
 * carries full text parity). One page: every listed unit (town
 * units at appraisal, citizen units at their premium, player
 * resales at their set price) plus the viewer's own units with
 * their management actions (list at appraisal / delist / town
 * buyback at appraisal × 0.8). §53 (1.5.16): an owner's
 * right-click cycles the unit's rent through the government
 * policy ladder (the text door, /property rent, names any
 * amount). All money moves through NpcManager's property
 * transactions — the board is a door, not a second
 * implementation.
 */
public final class HousingBoard implements Listener {
    private static final String T = "§8Argutus Property";
    private final NpcManager manager;

    public HousingBoard(NpcManager manager) { this.manager = manager; }

    // §67 addendum 5 (1.5.30, GUI-flow L-1): the board root gains its way home —
    // wired by ArgutusNpcs.onEnable to the hub (it was a one-way door: close-only).
    private java.util.function.Consumer<Player> backToHub;
    public void setBackToHub(java.util.function.Consumer<Player> backToHub) { this.backToHub = backToHub; }

    // §67 addendum 5 (1.5.30, GUI-flow S-7): the town buyback is a sale — it runs
    // the two-click arm like every other irreversible in the plugin.
    private final Map<UUID, String> buybackArm = new HashMap<>();

    // Pre-deploy fix wave (1.5.27, PD-4): panel paging on the Gazette pattern — no silent caps.
    private final Map<UUID, Map<String, Integer>> panelPages = new HashMap<>();

    private int pageOf(Player p, String key) {
        return panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).getOrDefault(key, 0);
    }

    private int paginate(Inventory inv, Player p, String key, int total, int perPage, int prevSlot, int nextSlot) {
        int pages = GuiSteps.pageCount(total, perPage);
        int page = GuiSteps.clampPage(pageOf(p, key), total, perPage);
        if (pages > 1) {
            if (page > 0) inv.setItem(prevSlot, item(Material.ARROW, "§ePrev page", "§8pg:" + key + ":prev", "§7Page " + (page + 1) + " of " + pages));
            if (page < pages - 1) inv.setItem(nextSlot, item(Material.ARROW, "§eNext page", "§8pg:" + key + ":next", "§7Page " + (page + 1) + " of " + pages));
        }
        return page;
    }

    private void reopenPage(Player p, String key) {
        switch (key) {
            case "housing-board" -> openBoard(p);
            case "investments" -> openInvestments(p);
            case "invest-companies" -> openInvestCompanies(p);
            case "invest-towns" -> openInvestTowns(p);
            case "invest-projects" -> {
                InvFlow cur = invFlow.get(p.getUniqueId());
                var t = cur == null || cur.townId() == null ? null : manager.towns().townById(cur.townId());
                if (t != null) openInvestProjects(p, t); else openInvestments(p);
            }
            default -> openBoard(p);
        }
    }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    public void openBoard(Player p) {
        List<Map<String, Object>> shown = new ArrayList<>();
        for (Map<String, Object> u : manager.town().propertyUnits) {
            boolean mine = "PLAYER".equals(u.get("ownerType"))
                    && p.getUniqueId().toString().equals(String.valueOf(u.get("ownerId")));
            if (mine || PropertyData.listedPrice(u) != null) shown.add(u);
        }
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Housing Board");
        // 1.5.27 (PD-4): units page at 45/page (slot 53 stays the investments button; arrows at 45/46).
        int page = paginate(inv, p, "housing-board", shown.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, shown.size()); idx++) {
            Map<String, Object> u = shown.get(idx);
            String unitId = PropertyData.unitId(u);
            boolean mine = "PLAYER".equals(u.get("ownerType"))
                    && p.getUniqueId().toString().equals(String.valueOf(u.get("ownerId")));
            Double price = PropertyData.listedPrice(u);
            double appraisal = manager.appraisalOf(u);
            String townName = townNameOf(u);
            String template = templateOf(u);
            ItemStack it;
            if (mine) {
                Double set = PropertyData.ownerRent(u);
                it = item(Material.RED_BED, "§a" + template + " §7— yours (" + unitId + ")",
                        "§7Town: " + townName,
                        "§7Appraisal: " + (long) Math.ceil(appraisal) + " · Town buyback: " + (long) Math.ceil(appraisal * 0.8),
                        "§7Rent: " + (long) Math.ceil(manager.effectiveRentOf(u)) + "/day"
                                + (set != null ? " (you set " + (long) Math.ceil(set) + ")" : " (default)"),
                        price != null ? "§eListed at " + (long) Math.ceil(price) + " — click to DELIST"
                                : "§eClick to LIST at appraisal (custom prices: /property sell)",
                        unitId.equals(buybackArm.get(p.getUniqueId()))
                                ? "§cShift-click again to CONFIRM the town BUYBACK at " + (long) Math.ceil(appraisal * 0.8)
                                : "§eShift-click (unlisted): town BUYBACK at 0.8× appraisal — two-click, the second sells",
                        "§eRight-click: cycle RENT (exact amounts: /property rent)",
                        PropertyData.isBnb(u)
                                ? "§aB&B: running — 2 guest rooms · " + PropertyData.bnbGuestNights(u) + " guest-night(s) so far — shift+right-click to STOP"
                                : "§eShift+right-click: run as a B&B (2 guest rooms — /property bnb)",
                        "§8unit:" + unitId);
            } else {
                String ownerKind = switch (String.valueOf(u.getOrDefault("ownerType", "TOWN"))) {
                    case "CITIZEN" -> "citizen seller";
                    case "PLAYER" -> "player resale";
                    default -> "town";
                };
                // §67 addendum 3 (1.5.28, FA-10): the row carries the full
                // /property info field set (appraisal, effective + owner-set
                // rent, tenancy) — the same reads the text leg prints, so the
                // pre-purchase information exists before the one-step buy.
                Double setRent = PropertyData.ownerRent(u);
                String tenant = String.valueOf(u.getOrDefault("tenant", ""));
                it = item(Material.WHITE_BED, "§f" + template + " §7— " + townName,
                        "§7Seller: " + ownerKind,
                        "§aPrice: " + (long) Math.ceil(price == null ? 0 : price),
                        "§7Appraisal: " + (long) Math.ceil(appraisal)
                                + " · Rent: " + (long) Math.ceil(manager.effectiveRentOf(u)) + "/day"
                                + (setRent != null ? " (owner-set " + (long) Math.ceil(setRent) + ")" : " (default)"),
                        tenant.isBlank() ? "§7Untenanted" : "§7Tenanted by a citizen",
                        PropertyData.isBnb(u) ? "§aRuns as a B&B — 2 guest rooms for §63 tourists" : "§7Not a B&B",
                        "§eClick to BUY",
                        "§8unit:" + unitId);
            }
            inv.setItem(slot++, it);
        }
        if (shown.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§7No homes on the board",
                "§7Town and citizen units list here as they come up for sale."));
        // §56 (1.5.18): the investments page — the board SHOWS what /invest info says,
        // including COMPANY escrows and positions held by companies the viewer leads.
        int escrows = 0, positions = 0;
        for (Map<String, Object> e : manager.town().propertyEscrows) {
            var c = PropertyData.contributions(e);
            if (c.get(p.getUniqueId().toString()) instanceof Number n && n.doubleValue() > 0) escrows++;
            for (var company : myCompanies(p))
                if (c.get(PropertyData.companyKey(company.id().toString())) instanceof Number n && n.doubleValue() > 0) escrows++;
        }
        for (Map<String, Object> pos : manager.town().propertyPositions) if (positionMine(p, pos)) positions++;
        inv.setItem(53, item(Material.PAPER, "§eYour investments",
                "§7Escrows: " + escrows + " · Positions: " + positions,
                "§7Includes company holdings you lead (§56).",
                "§eClick to view",
                "§8page:investments"));
        // §67 addendum 5 (1.5.30, GUI-flow L-1/S-11): Back home at the standard slot 49.
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:hub"));
        p.openInventory(inv);
    }

    // §67 (1.5.25, V-49/V-50): the invest flow's working state (companyId null = personal purse).
    private record InvFlow(String companyId, String townId, String template) { }
    private final java.util.Map<java.util.UUID, InvFlow> invFlow = new java.util.HashMap<>();

    /** §56: the investments page — escrows + positions (personal and company), mirroring /invest info.
     *  §67: no longer display-only — the Invest buttons run the /invest flow in-panel. */
    public void openInvestments(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Investments");
        // 1.5.27 (PD-4): escrow + position rows are one sequence — it pages as one
        // list (36/page; 45/46 stay the Invest buttons; arrows at 36/37).
        List<ItemStack> rows = new ArrayList<>();
        for (Map<String, Object> e : manager.town().propertyEscrows) {
            var c = PropertyData.contributions(e);
            if (c.get(p.getUniqueId().toString()) instanceof Number n && n.doubleValue() > 0) {
                rows.add(item(Material.GOLD_INGOT, "§eEscrow — " + String.valueOf(e.getOrDefault("template", "?")),
                        "§7You escrowed " + (long) Math.ceil(n.doubleValue())
                                + " · unspent balance " + (long) Math.ceil(PropertyData.escrowBalance(e))
                                + " of " + (long) Math.ceil(PropertyData.escrowTotal(e)) + " contributed"));
            }
            for (var company : myCompanies(p)) {
                if (c.get(PropertyData.companyKey(company.id().toString())) instanceof Number n && n.doubleValue() > 0) {
                    rows.add(item(Material.GOLD_INGOT, "§eCompany escrow — " + String.valueOf(e.getOrDefault("template", "?")),
                            "§7" + company.name() + " escrowed " + (long) Math.ceil(n.doubleValue())
                                    + " · unspent balance " + (long) Math.ceil(PropertyData.escrowBalance(e))
                                    + " of " + (long) Math.ceil(PropertyData.escrowTotal(e)) + " contributed"));
                }
            }
        }
        for (Map<String, Object> pos : manager.town().propertyPositions) {
            if (!positionMine(p, pos)) continue;
            boolean company = "COMPANY".equals(PropertyData.investorType(pos));
            rows.add(item(Material.EMERALD, "§aPosition — " + String.valueOf(pos.getOrDefault("template", "?")),
                    "§7Holder: " + (company ? "company" : "you"),
                    "§7Principal " + (long) Math.ceil(PropertyData.posDouble(pos, "principal"))
                            + " · returned " + (long) Math.ceil(PropertyData.posDouble(pos, "returned"))
                            + (Boolean.TRUE.equals(pos.get("retired")) ? " · RETIRED" : " · active")));
        }
        int page = paginate(inv, p, "investments", rows.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 36); idx < GuiSteps.pageEnd(page, 36, rows.size()); idx++)
            inv.setItem(slot++, rows.get(idx));
        if (rows.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§7No investments yet",
                "§7/invest funds a town's queued build; company treasuries invest too (§56)."));
        // §67 (V-49/V-50): the invest doors — personal, and company for the companies you lead.
        inv.setItem(45, item(Material.GOLD_INGOT, "§eInvest (personal)…",
                "§7Fund a town's queued build from your purse — pick town, project, amount", "§8inv:personal"));
        if (!myCompanies(p).isEmpty())
            inv.setItem(46, item(Material.GOLD_INGOT, "§eInvest (company)…",
                    "§7Fund from a company treasury you lead — pick company, town, project, amount", "§8inv:company"));
        // §71 (1.5.34): the Give door beside Invest — a gift, not a position: it comes back never.
        if (!myCompanies(p).isEmpty())
            inv.setItem(47, item(Material.GOLD_NUGGET, "§eGive (company)…",
                    "§7Donate from a company treasury you lead — pick company, town, amount.",
                    "§7A gift forms no escrow and no position (§71), as /donate settles it", "§8give:start"));
        // §67 addendum 5 (1.5.30, GUI-flow S-11): sub-panel backs are ARROW at 49,
        // the plugin standard (they were BARRIER at 53).
        inv.setItem(49, item(Material.ARROW, "§7Back to the housing board", "§8page:board"));
        p.openInventory(inv);
    }

    /** §67: the company picker (only reached when the viewer leads 2+ companies). */
    private void openInvestCompanies(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Invest Company");
        // 1.5.27 (PD-4): the company picker pages.
        var companies = myCompanies(p);
        int page = paginate(inv, p, "invest-companies", companies.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, companies.size()); idx++) {
            var c = companies.get(idx);
            inv.setItem(slot++, item(Material.GOLD_INGOT, "§e" + c.name(),
                    "§7Treasury invests through the escrow, like /invest company", "§8invco:" + c.id()));
        }
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    /** §67: the town picker — every standing town. */
    private void openInvestTowns(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Invest Town");
        // 1.5.27 (PD-4): the town picker pages.
        List<com.argutus.npcs.model.Town> standing = new ArrayList<>();
        for (var t : manager.town().towns) if (!t.dissolved) standing.add(t);
        int page = paginate(inv, p, "invest-towns", standing.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, standing.size()); idx++) {
            var t = standing.get(idx);
            inv.setItem(slot++, item(Material.OAK_DOOR, "§e" + t.name,
                    "§7Its queued builds can be escrowed", "§8invtown:" + t.id));
        }
        if (standing.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§7No towns stand"));
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    /** §67: the project picker — the town's queued/active build templates (the /invest targets). */
    private void openInvestProjects(Player p, com.argutus.npcs.model.Town t) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Invest Project");
        // 1.5.27 (PD-4): the project picker pages.
        List<ItemStack> picks = new ArrayList<>();
        java.util.Set<String> seen = new java.util.TreeSet<>();
        for (var pn : manager.townNeedsReport(t).allProjects()) {
            if (!seen.add(pn.template())) continue;
            picks.add(item(Material.BRICKS, "§e" + pn.template(),
                    "§7" + pn.state() + " in " + t.name, "§8invproj:" + pn.template()));
        }
        int page = paginate(inv, p, "invest-projects", picks.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, picks.size()); idx++)
            inv.setItem(slot++, picks.get(idx));
        if (picks.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§7No queued builds in " + t.name,
                "§7/invest names the same list — nothing to fund here right now."));
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    /** §67: the amount ladder — the final click executes through the manager. */
    private void openInvestAmounts(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Invest Amount");
        // §67 addendum 5 (1.5.30, GUI-flow S-6): the amount screen RESTATES what is
        // being funded — the flow state was carried invisibly, so the escrowing
        // click named no town, no project, and no purse.
        InvFlow cur = invFlow.get(p.getUniqueId());
        if (cur != null) {
            var t = cur.townId() == null ? null : manager.towns().townById(cur.townId());
            String purse = "your own purse";
            if (cur.companyId() != null) {
                var co = myCompanies(p).stream().filter(c -> c.id().toString().equals(cur.companyId())).findFirst().orElse(null);
                purse = co != null ? co.name() + "'s treasury" : "a company treasury";
            }
            inv.setItem(4, item(Material.PAPER, "§eInvest in " + (t == null ? "?" : t.name),
                    "§7Project: §f" + (cur.template() == null ? "?" : cur.template()),
                    "§7Purse: §f" + purse,
                    "§7Pick the amount — it escrows at once"));
        }
        int[] amounts = {50, 100, 250, 500, 1000};
        int[] slots = {10, 12, 14, 16, 20};
        for (int k = 0; k < amounts.length; k++)
            inv.setItem(slots[k], item(Material.GOLD_INGOT, "§eInvest " + amounts[k],
                    "§7Escrowed at once — refunds ride the project's fate, as /invest settles them", "§8invamt:" + amounts[k]));
        // §67 addendum 3 (1.5.28, FA-7f): the text leg's free amount
        // (/invest … <amount>) as a chat prompt — the ladder stays for speed.
        inv.setItem(22, item(Material.GOLD_INGOT, "§eCustom amount…",
                "§7Type any amount in chat — escrowed at once, as /invest settles it", "§8invamt:custom"));
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------ §71 Give flow (1.5.34)

    private record GiveFlow(String companyId, String townId) { }
    private final java.util.Map<java.util.UUID, GiveFlow> giveFlow = new java.util.HashMap<>();

    private void openGiveCompanies(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Give Company");
        var companies = myCompanies(p);
        int page = paginate(inv, p, "give-companies", companies.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, companies.size()); idx++) {
            var c = companies.get(idx);
            inv.setItem(slot++, item(Material.GOLD_NUGGET, "§e" + c.name(),
                    "§7Its treasury gives — a gift comes back never, like /donate", "§8giveco:" + c.id()));
        }
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    private void openGiveTowns(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Give Town");
        List<com.argutus.npcs.model.Town> standing = new ArrayList<>();
        for (var t : manager.town().towns) if (!t.dissolved && !t.village) standing.add(t);
        int page = paginate(inv, p, "give-towns", standing.size(), 45, 45, 46);
        int slot = 0;
        for (int idx = GuiSteps.pageStart(page, 45); idx < GuiSteps.pageEnd(page, 45, standing.size()); idx++) {
            var t = standing.get(idx);
            inv.setItem(slot++, item(Material.OAK_DOOR, "§e" + t.name,
                    "§7The receiving town's government frames the gift (§71)", "§8givetown:" + t.id));
        }
        if (standing.isEmpty()) inv.setItem(22, item(Material.BARRIER, "§7No towns stand"));
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    private void openGiveAmounts(Player p) {
        Inventory inv = Bukkit.createInventory(null, 54, T + " · Give Amount");
        GiveFlow cur = giveFlow.get(p.getUniqueId());
        if (cur != null) {
            var t = cur.townId() == null ? null : manager.towns().townById(cur.townId());
            var co = myCompanies(p).stream().filter(c -> c.id().toString().equals(cur.companyId())).findFirst().orElse(null);
            inv.setItem(4, item(Material.PAPER, "§eGive to " + (t == null ? "?" : t.name),
                    "§7Purse: §f" + (co != null ? co.name() + "'s treasury" : "a company treasury"),
                    "§7Pick the amount — it lands at once and comes back never"));
        }
        int[] amounts = {50, 100, 250, 500, 1000};
        int[] slots = {10, 12, 14, 16, 20};
        for (int k = 0; k < amounts.length; k++)
            inv.setItem(slots[k], item(Material.GOLD_NUGGET, "§eGive " + amounts[k],
                    "§7Lands at once — no escrow, no position, no refund, as /donate settles it", "§8giveamt:" + amounts[k]));
        inv.setItem(49, item(Material.ARROW, "§7Back", "§8page:investments"));
        p.openInventory(inv);
    }

    /** §71: the one Give execution — the same NpcManager.donateCompany call /donate makes. */
    private void runGive(Player p, GiveFlow cur, double amount) {
        if (cur == null || cur.townId() == null) { openInvestments(p); return; }
        var t = manager.towns().townById(cur.townId());
        if (t == null) { openInvestments(p); return; }
        var co = myCompanies(p).stream().filter(c -> c.id().toString().equals(cur.companyId())).findFirst().orElse(null);
        String msg = co == null ? "That company is no longer yours to sign for." : manager.donateCompany(p, co, t, amount);
        p.sendMessage("§e" + msg);
        openInvestments(p);
    }

    /** §67 addendum 3 (1.5.28, FA-7f): the one invest execution — ladder
     *  clicks and the custom-amount prompt both land here. */
    private void runInvest(Player p, InvFlow cur, double amount) {
        if (cur == null || cur.townId() == null || cur.template() == null) { openInvestments(p); return; }
        var t = manager.towns().townById(cur.townId());
        if (t == null) { openInvestments(p); return; }
        String msg;
        if (cur.companyId() == null) {
            msg = manager.invest(p, t, cur.template(), amount);
        } else {
            var co = myCompanies(p).stream().filter(c -> c.id().toString().equals(cur.companyId())).findFirst().orElse(null);
            msg = co == null ? "That company is no longer yours to sign for." : manager.investCompany(p, co, t, cur.template(), amount);
        }
        p.sendMessage("§e" + msg);
        openInvestments(p);
    }

    private boolean positionMine(Player p, Map<String, Object> pos) {
        if ("COMPANY".equals(PropertyData.investorType(pos)))
            return myCompanies(p).stream().anyMatch(c -> c.id().toString().equals(PropertyData.investorId(pos)));
        return p.getUniqueId().toString().equals(PropertyData.investorId(pos));
    }

    private List<com.argutus.npcs.hook.CompaniesHook.CompanyInfo> myCompanies(Player p) {
        if (!manager.companies().available()) return List.of();
        List<com.argutus.npcs.hook.CompaniesHook.CompanyInfo> out = new ArrayList<>();
        for (var c : manager.companies().allCompanies()) if (p.getUniqueId().equals(c.ceo())) out.add(c);
        return out;
    }

    private String townNameOf(Map<String, Object> u) {
        String tid = String.valueOf(u.getOrDefault("townId", ""));
        if (!tid.isBlank()) {
            var t = manager.towns().townById(tid);
            if (t != null) return t.name;
        }
        var cap = manager.town().capitalOf(String.valueOf(u.getOrDefault("factionId", "")));
        return cap != null ? cap.name : "Unknown town";
    }

    private String templateOf(Map<String, Object> u) {
        for (Map<String, Object> pr : manager.town().projects)
            if (String.valueOf(u.get("projectId")).equals(String.valueOf(pr.get("id"))))
                return String.valueOf(pr.getOrDefault("template", "HOME"));
        return "HOME";
    }

    private static String loreId(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String line : it.getItemMeta().getLore()) if (line.startsWith(prefix)) return line.substring(prefix.length());
        return null;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        // 1.5.27 (PD-4): page navigation — the lore carries panel key + direction.
        String pg = loreId(e.getCurrentItem(), "§8pg:");
        if (pg != null) {
            int cut = pg.lastIndexOf(':');
            String key = pg.substring(0, cut);
            int delta = pg.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            reopenPage(p, key);
            return;
        }
        String page = loreId(e.getCurrentItem(), "§8page:");
        if ("hub".equals(page)) { // §67 addendum 5 (L-1): the board root's way home
            if (backToHub != null) backToHub.accept(p); else p.closeInventory();
            return;
        }
        if ("investments".equals(page)) { openInvestments(p); return; }
        if ("board".equals(page)) { openBoard(p); return; }
        // §67 (V-49/V-50): the invest flow — every step is state + a panel; the last click
        // executes through the SAME manager calls /invest makes.
        String invStart = loreId(e.getCurrentItem(), "§8inv:");
        if ("personal".equals(invStart)) { invFlow.put(p.getUniqueId(), new InvFlow(null, null, null)); openInvestTowns(p); return; }
        if ("company".equals(invStart)) {
            var mine = myCompanies(p);
            if (mine.isEmpty()) { p.sendMessage("§cYou lead no company."); return; }
            if (mine.size() == 1) { invFlow.put(p.getUniqueId(), new InvFlow(mine.get(0).id().toString(), null, null)); openInvestTowns(p); }
            else openInvestCompanies(p);
            return;
        }
        String invCo = loreId(e.getCurrentItem(), "§8invco:");
        if (invCo != null) { invFlow.put(p.getUniqueId(), new InvFlow(invCo, null, null)); openInvestTowns(p); return; }
        String invTown = loreId(e.getCurrentItem(), "§8invtown:");
        if (invTown != null) {
            InvFlow cur = invFlow.getOrDefault(p.getUniqueId(), new InvFlow(null, null, null));
            invFlow.put(p.getUniqueId(), new InvFlow(cur.companyId(), invTown, null));
            var t = manager.towns().townById(invTown);
            if (t != null) openInvestProjects(p, t); else openInvestments(p);
            return;
        }
        String invProj = loreId(e.getCurrentItem(), "§8invproj:");
        if (invProj != null) {
            InvFlow cur = invFlow.getOrDefault(p.getUniqueId(), new InvFlow(null, null, null));
            invFlow.put(p.getUniqueId(), new InvFlow(cur.companyId(), cur.townId(), invProj));
            openInvestAmounts(p);
            return;
        }
        String invAmt = loreId(e.getCurrentItem(), "§8invamt:");
        if (invAmt != null) {
            if (invAmt.equals("custom")) {
                // §67 addendum 3 (1.5.28, FA-7f): free amount via the house chat
                // capture — the flow stays parked until the amount lands.
                ChatPrompt.ask(p, "§eInvestment amount:", text -> {
                    InvFlow cur = invFlow.remove(p.getUniqueId());
                    try { runInvest(p, cur, Double.parseDouble(text.trim())); }
                    catch (NumberFormatException ex) { p.sendMessage("§cAmount must be a number."); openInvestments(p); }
                }, () -> openInvestments(p));
                return;
            }
            InvFlow cur = invFlow.remove(p.getUniqueId());
            double amount;
            try { amount = Double.parseDouble(invAmt); } catch (NumberFormatException ex) { return; }
            runInvest(p, cur, amount);
            return;
        }
        // §71 (1.5.34): the Give flow — state + panels, executing through donateCompany like /donate.
        String giveStart = loreId(e.getCurrentItem(), "§8give:");
        if ("start".equals(giveStart)) {
            var mine = myCompanies(p);
            if (mine.isEmpty()) { p.sendMessage("§cYou lead no company."); return; }
            if (mine.size() == 1) { giveFlow.put(p.getUniqueId(), new GiveFlow(mine.get(0).id().toString(), null)); openGiveTowns(p); }
            else openGiveCompanies(p);
            return;
        }
        String giveCo = loreId(e.getCurrentItem(), "§8giveco:");
        if (giveCo != null) { giveFlow.put(p.getUniqueId(), new GiveFlow(giveCo, null)); openGiveTowns(p); return; }
        String giveTown = loreId(e.getCurrentItem(), "§8givetown:");
        if (giveTown != null) {
            GiveFlow cur = giveFlow.getOrDefault(p.getUniqueId(), new GiveFlow(null, null));
            giveFlow.put(p.getUniqueId(), new GiveFlow(cur.companyId(), giveTown));
            openGiveAmounts(p);
            return;
        }
        String giveAmt = loreId(e.getCurrentItem(), "§8giveamt:");
        if (giveAmt != null) {
            GiveFlow cur = giveFlow.remove(p.getUniqueId());
            double amount;
            try { amount = Double.parseDouble(giveAmt); } catch (NumberFormatException ex) { return; }
            runGive(p, cur, amount);
            return;
        }
        String unitId = loreId(e.getCurrentItem(), "§8unit:");
        if (unitId == null) return;
        var unit = PropertyData.findUnit(manager.town().propertyUnits, unitId);
        if (unit == null) { openBoard(p); return; }
        boolean mine = "PLAYER".equals(unit.get("ownerType"))
                && p.getUniqueId().toString().equals(String.valueOf(unit.get("ownerId")));
        if (!mine) {
            buybackArm.remove(p.getUniqueId());
            p.sendMessage("§e" + manager.propertyBuy(p, unitId));
        } else if (e.isRightClick() && e.isShiftClick()) {
            // §69 (1.5.34): the board's B&B row action — the same manager
            // call /property bnb makes, toggling the unit's flag.
            p.sendMessage("§e" + manager.propertySetBnb(p, unitId, !PropertyData.isBnb(unit)));
        } else if (e.isRightClick()) {
            // §53: right-click on your own unit cycles its rent through the policy ladder.
            p.sendMessage("§e" + manager.propertyCycleRent(p, unitId));
        } else if (PropertyData.listedPrice(unit) != null) {
            buybackArm.remove(p.getUniqueId());
            p.sendMessage("§e" + manager.propertySetListing(p, unitId, 0));
        } else {
            // Own + unlisted: a plain click lists at appraisal; shift-click takes the town buyback.
            if (e.isShiftClick()) {
                // §67 addendum 5 (1.5.30, GUI-flow S-7): the buyback SELLS the home —
                // the first shift-click arms at the printed price, the second sells.
                if (!unitId.equals(buybackArm.get(p.getUniqueId()))) {
                    buybackArm.put(p.getUniqueId(), unitId);
                    p.sendMessage("§eTown buyback at " + (long) Math.ceil(manager.appraisalOf(unit) * 0.8)
                            + "? Shift-click the unit again to CONFIRM the sale.");
                } else {
                    buybackArm.remove(p.getUniqueId());
                    p.sendMessage("§e" + manager.propertyBuyback(p, unitId));
                }
            } else {
                buybackArm.remove(p.getUniqueId());
                double a = manager.appraisalOf(unit);
                p.sendMessage(a > 0 ? "§e" + manager.propertySetListing(p, unitId, a)
                        : "§cThat unit has no appraisal yet — try /property sell " + unitId + " <price>.");
            }
        }
        openBoard(p);
    }
}
