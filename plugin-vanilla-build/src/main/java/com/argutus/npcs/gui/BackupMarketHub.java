package com.argutus.npcs.gui;

import com.argutus.npcs.BackupMarketCommands;
import com.argutus.npcs.NpcManager;
import com.argutus.npcs.logic.BackupMarketMath;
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
 * §67 (1.5.25, V-51) — the Backup Market panel: the GUI door for
 * /backupmarket (§51). It renders the same snapshot the text door
 * trades against and executes through BackupMarketCommands' own
 * trade code — one market, two doors, no parallel implementation.
 * The door exists only while DivinityEconomy is down; the gate
 * text is the text command's own refusal, shared verbatim.
 *
 * §51.7 (1.5.38): the board's contents follow the per-item-class
 * access rule — during an outage it shows everything the backup
 * can quote; while DivinityEconomy is live it shows modded items
 * only (their only market), settling in real money. Item identity
 * on the board is the ItemKeys key: canonical names for vanilla,
 * registry keys for modded items.
 *
 * §51.8 (1.5.43): under the stand-down (backup-market.enabled
 * false) this panel never opens — the shared gateError carries
 * the closed text — and clicks in an already-open panel funnel
 * into the same gated trade methods, so the buttons refuse
 * identically. No hub-side flag read exists on purpose: the
 * command layer is the one seat of the verdict.
 */
public final class BackupMarketHub implements Listener {
    private static final String T = "§8Argutus Backup Market";
    private static final int[] QTYS = {1, 8, 32, 64, 256, 640};
    private final NpcManager manager;
    private final BackupMarketCommands commands;
    private Consumer<Player> backToHub;
    private final Map<UUID, String> selectedItem = new ConcurrentHashMap<>();

    public BackupMarketHub(NpcManager manager, BackupMarketCommands commands) {
        this.manager = manager;
        this.commands = commands;
    }

    public void setBackToHub(Consumer<Player> back) { this.backToHub = back; }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        if (lore.length > 0) meta.setLore(List.of(lore));
        it.setItemMeta(meta);
        return it;
    }

    private static String fmt(double v) { return String.valueOf(Math.round(v * 100.0) / 100.0); }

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

    public void openMarket(Player p) {
        String gate = commands.gateError(p);
        if (gate != null) { p.sendMessage(gate); return; }
        var store = manager.priceBackup();
        var hook = manager.marketPrices();
        boolean live = hook.marketLive();
        Inventory i = Bukkit.createInventory(null, 54, T + " · Board");
        // §51.7 (1.5.38): the header names the mode — during an outage the ledger
        // balance, as ever; while Divinity is live the board is the modded-item
        // market and trades settle in real money.
        if (live) {
            var eco = manager.economy();
            i.setItem(4, item(Material.GOLD_INGOT, "§6Balance: §f" + (eco == null ? "—" : fmt(eco.getBalance(p))),
                    "§7DivinityEconomy is live — vanilla items trade at §f/market§7.",
                    "§7Modded items (Divinity never prices them) trade here, settling in real money.",
                    "§7Prices are the reference book's quotes — they move as the backup trades."));
        } else {
            i.setItem(4, item(Material.GOLD_INGOT, "§6Backup balance: §f" + fmt(store.ledgerBalance(p.getUniqueId())),
                    "§7Settles into your real balance when DivinityEconomy returns.",
                    "§7Prices are the §50 shadow quotes — they move as the backup trades."));
        }
        i.setItem(8, item(Material.HOPPER, "§eSell hand", "§7Sell the stack in your main hand at the shadow sell price", "§8bmsellhand:1"));
        // §51.7: the board lists the tradeable keys for this mode — everything
        // during an outage, modded keys only while Divinity is live.
        List<String> tradeable = new ArrayList<>();
        for (String key : store.tradeableKeys()) {
            if (live && !com.argutus.npcs.logic.ItemKeys.isModdedKey(key)) continue;
            if (store.mimicPrice(key) != null) tradeable.add(key);
        }
        tradeable.sort(String::compareTo);
        int page = paginate(i, p, "bm-board", tradeable.size(), 36, 45, 46);
        int slot = 9;
        for (int idx = com.argutus.npcs.logic.GuiSteps.pageStart(page, 36); idx < com.argutus.npcs.logic.GuiSteps.pageEnd(page, 36, tradeable.size()); idx++) {
            String key = tradeable.get(idx);
            Double quote = store.mimicPrice(key);
            Material mat = Material.matchMaterial(key);
            i.setItem(slot++, item(mat == null ? Material.PAPER : mat, "§e" + key,
                    "§7Backup stock §f" + (long) Math.floor(store.shadowQty(key)),
                    "§7Buy §f" + fmt(BackupMarketMath.playerBuyUnit(quote, hook.buyScale()))
                            + " §7· Sell §f" + fmt(BackupMarketMath.playerSellUnit(quote, hook.sellScale())),
                    "§aClick for quantities",
                    "§8bm:" + key));
        }
        if (tradeable.isEmpty()) i.setItem(22, item(Material.PAPER, live ? "§7No modded items are priced in the reference book" : "§7Nothing tradeable in the snapshot"));
        i.setItem(49, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private void openQuantities(Player p, String key) {
        String gate = commands.gateError(p);
        if (gate != null) { p.sendMessage(gate); return; }
        selectedItem.put(p.getUniqueId(), key);
        var store = manager.priceBackup();
        var hook = manager.marketPrices();
        Double quote = store.mimicPrice(key);
        if (quote == null) { openMarket(p); return; }
        Inventory i = Bukkit.createInventory(null, 45, T + " · " + key);
        Material mat = Material.matchMaterial(key);
        i.setItem(4, item(mat == null ? Material.PAPER : mat, "§e" + key,
                "§7Backup stock §f" + (long) Math.floor(store.shadowQty(key)),
                "§7Buy §f" + fmt(BackupMarketMath.playerBuyUnit(quote, hook.buyScale()))
                        + " §7· Sell §f" + fmt(BackupMarketMath.playerSellUnit(quote, hook.sellScale())),
                "§7Your backup balance: §f" + fmt(store.ledgerBalance(p.getUniqueId()))));
        int s = 9;
        for (int q : QTYS) i.setItem(s++, item(Material.EMERALD, "§aBuy " + q, "§7At the shadow buy price (the book moves as it trades)", "§8bmbuy:" + q));
        s = 18;
        for (int q : QTYS) i.setItem(s++, item(Material.REDSTONE, "§cSell " + q, "§7From your inventory, at the shadow sell price (daily cap applies)", "§8bmsell:" + q));
        // §67 addendum 3 (1.5.28, FA-7g): the text leg's free quantity
        // (/backupmarket buy|sell <item> <qty>) as chat prompts — the
        // ladder stays for speed; the trade code's caps still judge.
        i.setItem(27, item(Material.EMERALD, "§aBuy custom…", "§7Type any quantity in chat — at the shadow buy price", "§8bmbuy:custom"));
        i.setItem(29, item(Material.REDSTONE, "§cSell custom…", "§7Type any quantity in chat — from your inventory (daily cap applies)", "§8bmsell:custom"));
        i.setItem(40, item(Material.ARROW, "§7Back"));
        p.openInventory(i);
    }

    private static String loreId(ItemStack it, String prefix) {
        if (it == null || !it.hasItemMeta() || it.getItemMeta().getLore() == null) return null;
        for (String l : it.getItemMeta().getLore()) if (l.startsWith(prefix)) return l.substring(prefix.length());
        return null;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTitle() == null || !e.getView().getTitle().startsWith(T)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String name = clicked.getItemMeta().getDisplayName();
        if (name.equals("§7Back")) {
            if (e.getView().getTitle().endsWith("Board")) { if (backToHub != null) backToHub.accept(p); else p.closeInventory(); }
            else openMarket(p);
            return;
        }
        // 1.5.27 (PD-4): page navigation — the lore carries panel key + direction.
        String pg = loreId(clicked, "§8pg:");
        if (pg != null) {
            int cut = pg.lastIndexOf(':');
            String key = pg.substring(0, cut);
            int delta = pg.endsWith(":next") ? 1 : -1;
            panelPages.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>())
                    .merge(key, delta, (a, b) -> Math.max(0, a + b));
            openMarket(p);
            return;
        }
        if (loreId(clicked, "§8bmsellhand:") != null) { commands.guiSellHand(p); openMarket(p); return; }
        String canon = loreId(clicked, "§8bm:");
        if (canon != null) { openQuantities(p, com.argutus.npcs.logic.ItemKeys.keyOf(canon)); return; }
        String buy = loreId(clicked, "§8bmbuy:");
        String sell = loreId(clicked, "§8bmsell:");
        String sel = selectedItem.get(p.getUniqueId());
        if (sel == null) return;
        // §67 addendum 3 (1.5.28, FA-7g): custom quantities via the house
        // chat capture — executed through the same guiBuy/guiSell code.
        if ("custom".equals(buy) || "custom".equals(sell)) {
            boolean isBuy = "custom".equals(buy);
            ChatPrompt.ask(p, "§eQuantity to " + (isBuy ? "buy" : "sell") + ":", text -> {
                try {
                    int q = Integer.parseInt(text.trim());
                    if (q <= 0) { p.sendMessage("§cQuantity must be positive."); }
                    else if (isBuy) commands.guiBuy(p, sel, q);
                    else commands.guiSell(p, sel, q);
                } catch (NumberFormatException ex) { p.sendMessage("§cQuantity must be a whole number."); }
                openQuantities(p, sel);
            }, () -> openQuantities(p, sel));
            return;
        }
        if (buy != null) { commands.guiBuy(p, sel, Integer.parseInt(buy)); openQuantities(p, sel); }
        else if (sell != null) { commands.guiSell(p, sel, Integer.parseInt(sell)); openQuantities(p, sel); }
    }
}
