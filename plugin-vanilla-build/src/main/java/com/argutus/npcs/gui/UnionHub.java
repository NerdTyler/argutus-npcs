package com.argutus.npcs.gui;

import com.argutus.npcs.NpcManager;
import com.argutus.npcs.store.IndustryData;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * §67 (1.5.25, V-52/V-53) — the Unions panel: the GUI door for
 * /union (§57). Same locals, same numbers as /union info and
 * /union list; the settle button runs NpcManager.unionSettleFor —
 * the very call the text settle runs, under the same reserve-floor
 * law. Display and one button; no second implementation.
 */
public final class UnionHub implements Listener {
    private static final String T = "§8Argutus Unions";
    private final NpcManager manager;
    private Consumer<Player> backToHub;
    private final Map<UUID, Boolean> showAll = new ConcurrentHashMap<>();

    public UnionHub(NpcManager manager) { this.manager = manager; }

    public void setBackToHub(Consumer<Player> back) { this.backToHub = back; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private String townNameOf(Map<String, Object> local) {
        String tid = String.valueOf(local.getOrDefault("townId", ""));
        String fid = String.valueOf(local.getOrDefault("factionId", ""));
        for (var t : manager.town().towns)
            if ((t.capital ? "" : t.id).equals(tid) && t.factionId.equals(fid)) return t.name;
        return tid.isBlank() ? "the capital" : tid;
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

    private static String loreId(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String l : it.getItemMeta().getLore()) if (l.startsWith(prefix)) return l.substring(prefix.length());
        return null;
    }

    public void openUnions(Player p) {
        boolean all = showAll.getOrDefault(p.getUniqueId(), false);
        var myFaction = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        Inventory i = Bukkit.createInventory(null, 54, T + (all ? " · All locals" : " · Your faction"));
        // 1.5.27 (PD-4): locals page at 36/page (45/47/49 are panel buttons; arrows at 36/37).
        List<Map<String, Object>> locals = new ArrayList<>();
        for (Map<String, Object> local : manager.town().unionLocals) {
            if ("SUPPRESSED".equals(IndustryData.localState(local))) continue;
            String fid = String.valueOf(local.getOrDefault("factionId", ""));
            if (!all && (myFaction == null || !myFaction.id().toString().equals(fid))) continue;
            locals.add(local);
        }
        int page = paginate(i, p, "unions", locals.size(), 36, 36, 37);
        int slot = 0;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 36, locals.size()); idx++) {
            Map<String, Object> local = locals.get(idx);
            i.setItem(slot++, item(Material.IRON_PICKAXE, "§e" + String.valueOf(local.getOrDefault("industry", "?")) + " union — " + townNameOf(local),
                    "§7State: §f" + IndustryData.localState(local) + " §7· members §f" + IndustryData.members(local).size(),
                    "§7Fund: §f" + (long) Math.ceil(IndustryData.fund(local)),
                    IndustryData.arrearsAmount(local) > 0
                            ? "§cArrears: " + (long) Math.ceil(IndustryData.arrearsAmount(local)) + " (" + IndustryData.arrearsDays(local) + "d)"
                            : "§aNo arrears",
                    IndustryData.contentDays(local) >= 7 ? "§aContented (+10% output)" : "§7Not contented",
                    "§7Leader: §f" + local.getOrDefault("leader-name", "(none yet)")
                            + " §7· wage floor §f" + (long) (local.get("wage-floor-pct") instanceof Number n ? n.doubleValue() : 0) + "%"
                            + (Boolean.TRUE.equals(local.get("quality-mark")) ? " §7· §aquality mark" : "")
                            + (Boolean.TRUE.equals(local.get("underground")) ? " §c· UNDERGROUND" : ""),
                    "§7Endorses: §f" + local.getOrDefault("endorsement", "(none)")));
        }
        if (locals.isEmpty()) i.setItem(22, item(Material.PAPER, "§7No union locals here",
                all ? "§7Locals form at the daily cycle where the government allows."
                    : "§7None in your faction's towns — view all locals with the toggle below."));
        i.setItem(45, item(Material.COMPASS, all ? "§eView: ALL locals" : "§eView: your faction",
                "§7Click to switch between /union info and /union list"));
        i.setItem(47, item(Material.GOLD_INGOT, "§eSettle arrears",
                "§7Faction leaders settle their faction's union arrears in full",
                "§7from the treasury — the same call as /union settle"));
        i.setItem(51, item(Material.WRITABLE_BOOK, "§eBargain (first local)",
                "§7Faction leader bargains the wage floor — same call as /union bargain <industry>"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String name = clicked.getItemMeta().getDisplayName();
        if (name.equals("§7Back")) { if (backToHub != null) backToHub.accept(p); else p.closeInventory(); return; }
        // 1.5.27 (PD-4): page navigation — the lore carries panel key + direction.
        String pg = loreId(clicked, "§8pg:");
        if (pg != null) {
            int cut = pg.lastIndexOf(':');
            String key = pg.substring(0, cut);
            int delta = pg.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            openUnions(p);
            return;
        }
        if (name.contains("View:")) {
            showAll.put(p.getUniqueId(), !showAll.getOrDefault(p.getUniqueId(), false));
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).put("unions", 0); // the other view is a different list — start at its first page
            openUnions(p);
        } else if (name.contains("Bargain")) {
            var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
            String industry = null;
            if (f != null) for (var local : manager.town().unionLocals)
                if (f.id().toString().equals(String.valueOf(local.getOrDefault("factionId", "")))
                        && !"SUPPRESSED".equals(IndustryData.localState(local))) {
                    industry = String.valueOf(local.getOrDefault("industry", "")); break;
                }
            if (industry == null) p.sendMessage("§7No local to bargain with here.");
            else {
                String err = manager.unionAct(p, "bargain", industry, null);
                p.sendMessage(err == null ? "§aBargained with the " + industry + " local." : "§e" + err);
            }
            openUnions(p);
        } else if (name.contains("Settle arrears")) {
            for (String line : manager.unionSettleFor(p)) p.sendMessage("§e" + line);
            openUnions(p);
        }
    }
}
