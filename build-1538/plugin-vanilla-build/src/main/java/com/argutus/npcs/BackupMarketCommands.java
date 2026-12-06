package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.hook.MarketPriceHook;
import com.argutus.npcs.logic.BackupMarketMath;
import com.argutus.npcs.store.PriceBackupStore;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * §51 (1.5.15) BACKUP MARKET — player access (Tyler's order
 * 2026-11-29 11:49 EST: "Let players tap into to backup — if
 * divinity is ever down").
 *
 * /backupmarket balance | info <item> | buy <item> <qty> |
 * sell <item> <qty> | sell hand — mirroring Divinity's /market
 * shape. The door is OPEN only while DivinityEconomy is down
 * (BackupMarketMath.accessOpen — the same availability signal
 * §50's fallback prices from): while the real market is live
 * every subcommand points at /market instead. No parallel
 * market, ever.
 *
 * Money is the price-backup store's LEDGER: DivinityEconomy IS
 * the Vault provider, so with it down there is no economy to
 * touch — sales credit the ledger, buys debit it, it never goes
 * negative, and positive balances settle into real Vault
 * balances exactly once when Divinity returns
 * (NpcManager.settleBackupMarket). Prices are the §50 shadow
 * quotes with Divinity's own buy/sell scales; trades move the
 * one shared shadow book. Every trade lands in the persisted
 * trade log.
 */
public final class BackupMarketCommands implements CommandExecutor, TabCompleter {

    private final NpcManager manager;
    private com.argutus.npcs.gui.BackupMarketHub hub; // §67 (1.5.25): the GUI door (wired by ArgutusNpcs)

    public BackupMarketCommands(NpcManager manager) { this.manager = manager; }

    public void setHub(com.argutus.npcs.gui.BackupMarketHub hub) { this.hub = hub; }

    /**
     * §67 (1.5.25): the door check shared by the text command and the
     * Backup Market panel — the refusal text, or null when the door
     * is open (Divinity down + a snapshot exists). Opening the door
     * starts the outage bookkeeping, exactly as the text door does.
     */
    public String gateError(Player p) {
        var hook = manager.marketPrices();
        if (!BackupMarketMath.accessOpen(hook.marketLive()))
            return "§eDivinityEconomy is live — the real market is at §f/market§e. The backup market opens only while Divinity is down.";
        var store = manager.priceBackup();
        if (store.latest() == null)
            return "§cNo price backup exists yet — the backup market has no snapshot to trade against.";
        store.beginOutageIfNeeded(manager.town().dayIndex);
        return null;
    }

    /** GUI trade doors (§67): the panel calls the SAME trade code the text subcommands run. */
    public void guiBuy(Player p, String item, int qty) { buy(p, manager.priceBackup(), new String[]{"buy", item, String.valueOf(qty)}); }
    public void guiSell(Player p, String item, int qty) { sell(p, manager.priceBackup(), new String[]{"sell", item, String.valueOf(qty)}); }
    public void guiSellHand(Player p) { sell(p, manager.priceBackup(), new String[]{"sell", "hand"}); }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("§cThe backup market is player-only.");
            return true;
        }
        String gate = gateError(p);
        if (gate != null) { p.sendMessage(gate); return true; }
        if (args.length == 0 && hub != null) { hub.openMarket(p); return true; }
        var store = manager.priceBackup();
        String sub = args.length == 0 ? "balance" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "balance" -> p.sendMessage("§6Backup balance: §f" + fmt(store.ledgerBalance(p.getUniqueId()))
                    + "§6 — settles into your real balance when DivinityEconomy returns.");
            case "info" -> info(p, store, args);
            case "buy" -> buy(p, store, args);
            case "sell" -> sell(p, store, args);
            default -> p.sendMessage("§eUsage: /backupmarket balance | info <item> | buy <item> <qty> | sell <item> <qty> | sell hand");
        }
        return true;
    }

    private void info(Player p, PriceBackupStore store, String[] args) {
        if (args.length < 2) { p.sendMessage("§eUsage: /backupmarket info <item>"); return; }
        String canon = MarketPriceHook.canonical(args[1]);
        Double quote = store.mimicPrice(canon);
        if (quote == null) { p.sendMessage("§cNo backup price for " + canon + " — it is not in the last market snapshot."); return; }
        var hook = manager.marketPrices();
        p.sendMessage("§6" + canon + "§e — backup stock §f" + (long) Math.floor(store.shadowQty(canon))
                + "§e, buy §f" + fmt(BackupMarketMath.playerBuyUnit(quote, hook.buyScale()))
                + "§e, sell §f" + fmt(BackupMarketMath.playerSellUnit(quote, hook.sellScale())) + "§e (shadow price, moves as the backup trades).");
    }

    private void buy(Player p, PriceBackupStore store, String[] args) {
        if (args.length < 3) { p.sendMessage("§eUsage: /backupmarket buy <item> <qty>"); return; }
        String canon = MarketPriceHook.canonical(args[1]);
        int want = parseQty(args[2]);
        if (want <= 0) { p.sendMessage("§cQuantity must be a positive number."); return; }
        Double quote = store.mimicPrice(canon);
        if (quote == null) { p.sendMessage("§c" + canon + " is not traded on the backup market (no snapshot entry)."); return; }
        Material mat = Material.matchMaterial(canon);
        if (mat == null) { p.sendMessage("§c" + canon + " cannot be held as an item."); return; }
        int maxQty = manager.plugin().getConfig().getInt("director.backup-market-max-qty", 640);
        int qty = BackupMarketMath.buyQtyBounded(Math.min(want, maxQty), store.shadowQty(canon));
        if (qty <= 0) { p.sendMessage("§cThe backup holds no " + canon + " stock right now."); return; }
        double unit = BackupMarketMath.playerBuyUnit(quote, manager.marketPrices().buyScale());
        double cost = qty * unit;
        if (!store.ledgerDebit(p.getUniqueId(), cost)) {
            p.sendMessage("§cNot enough backup credit: " + qty + "× " + canon + " costs " + fmt(cost)
                    + ", your balance is " + fmt(store.ledgerBalance(p.getUniqueId()))
                    + " (short " + fmt(BackupMarketMath.shortfall(store.ledgerBalance(p.getUniqueId()), cost))
                    + "). Sell into the backup to earn credit.");
            return;
        }
        store.shadowImport(canon, qty);
        var leftover = p.getInventory().addItem(new ItemStack(mat, qty));
        leftover.values().forEach(it -> p.getWorld().dropItemNaturally(p.getLocation(), it));
        store.logTrade(new PriceBackupStore.TradeLogEntry(manager.town().dayIndex, p.getName(),
                p.getUniqueId().toString(), canon, qty, unit, -cost, store.ledgerBalance(p.getUniqueId())));
        store.save();
        p.sendMessage("§aBought " + qty + "× " + canon + " for " + fmt(cost) + " backup credit. Balance: "
                + fmt(store.ledgerBalance(p.getUniqueId())) + ".");
    }

    private void sell(Player p, PriceBackupStore store, String[] args) {
        if (args.length < 2) { p.sendMessage("§eUsage: /backupmarket sell <item> <qty> | sell hand"); return; }
        Material mat;
        int want;
        if (args[1].equalsIgnoreCase("hand")) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand == null || hand.getType() == Material.AIR) { p.sendMessage("§cYour hand is empty."); return; }
            mat = hand.getType();
            want = hand.getAmount();
        } else {
            if (args.length < 3) { p.sendMessage("§eUsage: /backupmarket sell <item> <qty>"); return; }
            mat = Material.matchMaterial(MarketPriceHook.canonical(args[1]));
            if (mat == null) { p.sendMessage("§cUnknown item: " + args[1]); return; }
            want = parseQty(args[2]);
            if (want <= 0) { p.sendMessage("§cQuantity must be a positive number."); return; }
        }
        String canon = MarketPriceHook.canonical(mat.name());
        Double quote = store.mimicPrice(canon);
        if (quote == null) { p.sendMessage("§c" + canon + " is not traded on the backup market (no snapshot entry)."); return; }
        int held = 0;
        for (ItemStack it : p.getInventory().getContents()) if (it != null && it.getType() == mat) held += it.getAmount();
        int maxQty = manager.plugin().getConfig().getInt("director.backup-market-max-qty", 640);
        int qty = Math.min(Math.min(want, held), maxQty);
        if (qty <= 0) { p.sendMessage("§cYou hold no " + canon + "."); return; }
        double unit = BackupMarketMath.playerSellUnit(quote, manager.marketPrices().sellScale());
        double cap = manager.plugin().getConfig().getDouble("director.backup-market-daily-sell-cap", 400);
        double headroom = BackupMarketMath.sellCreditHeadroom(store.soldToday(p.getUniqueId(), manager.town().dayIndex), cap);
        qty = BackupMarketMath.sellQtyUnderCap(qty, unit, headroom);
        if (qty <= 0) { p.sendMessage("§cDaily backup sell cap reached (" + fmt(cap) + " credit/day). Try again tomorrow."); return; }
        if (!BuildEngine.consume(p.getInventory(), mat, qty)) { p.sendMessage("§cCould not take the items — sale cancelled."); return; }
        double credit = qty * unit;
        store.ledgerCredit(p.getUniqueId(), credit);
        store.addSoldToday(p.getUniqueId(), manager.town().dayIndex, credit);
        store.shadowExport(canon, qty);
        store.logTrade(new PriceBackupStore.TradeLogEntry(manager.town().dayIndex, p.getName(),
                p.getUniqueId().toString(), canon, qty, unit, credit, store.ledgerBalance(p.getUniqueId())));
        store.save();
        p.sendMessage("§aSold " + qty + "× " + canon + " for " + fmt(credit) + " backup credit. Balance: "
                + fmt(store.ledgerBalance(p.getUniqueId())) + ".");
    }

    private static int parseQty(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private static String fmt(double v) { return String.valueOf(Math.round(v * 100.0) / 100.0); }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("balance", "info", "buy", "sell"))
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("info") || args[0].equalsIgnoreCase("buy") || args[0].equalsIgnoreCase("sell"))) {
            var latest = manager.priceBackup().latest();
            if (latest != null) {
                String pre = args[1].toUpperCase(Locale.ROOT);
                for (String item : latest.entries().keySet()) if (item.startsWith(pre)) out.add(item);
            }
            if (args[0].equalsIgnoreCase("sell") && "hand".startsWith(args[1].toLowerCase(Locale.ROOT))) out.add("hand");
        }
        return out;
    }
}
