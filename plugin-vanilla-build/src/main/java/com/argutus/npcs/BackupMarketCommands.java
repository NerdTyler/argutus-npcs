package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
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
 *
 * §51.7 (1.5.38) MODDED ITEMS (Tyler's amendments, 2026-12-06):
 * items keyed by a non-minecraft registry key (ItemKeys) trade
 * here at ALL times — Divinity never prices them, so the backup
 * is their only market and the outage-only rule binds vanilla
 * items only (BackupMarketMath.accessOpen, per item class).
 * Their price basis is the store's reference book (config table,
 * else the scrap default), moved by the same shadow machinery.
 * While Divinity is UP, modded trades settle in real Vault
 * money; while it is DOWN, they ride the §51 ledger like
 * everything else. The player sees one market: availability is
 * the only difference the mode makes.
 *
 * §51.8 (1.5.43) STAND-DOWN: config backup-market.enabled
 * (default true). False shuts this whole player surface down
 * for the Argutus Market switchover — every trade path refuses
 * with CLOSED_MESSAGE at the choke points below (gateError for
 * the doors, buy/sell themselves for execution, itemGateError
 * for quotes), the hub panel never opens, and nothing mutates
 * the ledger or the book. What does NOT stand down: recorded
 * ledger balances stay readable (/backupmarket balance) and
 * still settle via NpcManager.settleBackupMarket, and the §50
 * price book keeps maintaining — neither is a trade.
 *
 * §51.11 (1.5.48) SETTLEMENT INTEGRATES THE CURVE: buy/sell no
 * longer settle the whole quantity at the pre-trade quote (the
 * sell→buyback money-printer Argutus Market's §M23 fixed in its
 * own book). Settlement runs through the store's buyTotal /
 * sellTotal — the integral of the item's anchored curve over
 * the shadow travel the trade causes — so a round trip over the
 * same interval nets exactly 0 at 1.0 scales. The §51.7 Vault
 * leg rides the same two methods and is covered by construction.
 * Cap slicing, quantity bounding, the curve, its anchors and
 * the shadow's movement are all unchanged; info() still shows
 * the flat marginal quotes (display, not settlement).
 */
public final class BackupMarketCommands implements CommandExecutor, TabCompleter {

    private final NpcManager manager;
    private com.argutus.npcs.gui.BackupMarketHub hub; // §67 (1.5.25): the GUI door (wired by ArgutusNpcs)

    public BackupMarketCommands(NpcManager manager) { this.manager = manager; }

    public void setHub(com.argutus.npcs.gui.BackupMarketHub hub) { this.hub = hub; }

    /** §51.8 (1.5.43): the stand-down refusal — one text for every door (command, hub, quote). */
    public static final String CLOSED_MESSAGE = "§cThe backup market is closed — the market has moved to Argutus Market.";

    /** §51.8 (1.5.43): the master switch — config backup-market.enabled, default true (a fresh install behaves exactly as §51/§51.7 always have). */
    public boolean marketEnabled() {
        return manager.plugin().getConfig().getBoolean("backup-market.enabled", true);
    }

    /**
     * §67 (1.5.25): the door check shared by the text command and the
     * Backup Market panel — the refusal text, or null when the door
     * is open. §51.7 (1.5.38): the door's shape is per item class —
     * while Divinity is DOWN the full market opens under the outage
     * rules (a snapshot or a reference basis must exist to price
     * against; opening starts the outage bookkeeping, exactly as
     * the text door always did); while Divinity is UP the door
     * opens for MODDED items only, whose per-item verdict
     * (accessOpen) the trade paths judge — vanilla items refuse
     * there, at /market, never in parallel.
     */
    public String gateError(Player p) {
        if (!marketEnabled()) return CLOSED_MESSAGE; // §51.8 (1.5.43): stood down — every door refuses with the one text
        var hook = manager.marketPrices();
        if (hook.marketLive()) return null; // modded-only mode; the per-item guard carries the vanilla refusal
        var store = manager.priceBackup();
        if (store.latest() == null && !store.hasReferenceBasis())
            return "§cNo price backup exists yet — the backup market has no snapshot to trade against.";
        store.beginOutageIfNeeded(manager.town().dayIndex);
        return null;
    }

    /** §51.7: the per-item refusal when this item class may not trade right now, or null when it may. §51.8: the stand-down verdict rides the same seat — disabled refuses every class with the closed text. */
    private String itemGateError(String key) {
        boolean modded = com.argutus.npcs.logic.ItemKeys.isModdedKey(key);
        if (BackupMarketMath.accessOpen(marketEnabled(), manager.marketPrices().marketLive(), modded)) return null;
        if (!marketEnabled()) return CLOSED_MESSAGE;
        return "§eDivinityEconomy is live — §f" + key + "§e trades at §f/market§e. The backup market takes modded items (which Divinity never prices) at any time.";
    }

    /** §51.7: modded trades settle in real Vault money while Divinity is up; everything else rides the ledger. */
    private boolean vaultLeg(String key) {
        return com.argutus.npcs.logic.ItemKeys.isModdedKey(key) && manager.marketPrices().marketLive();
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
        var store = manager.priceBackup();
        String sub = args.length == 0 ? "balance" : args[0].toLowerCase(Locale.ROOT);
        if (!marketEnabled()) {
            // §51.8 (1.5.43) STAND-DOWN: no door opens and no trade runs — but a recorded
            // ledger balance is not a trade, and it stays readable worded as what it is.
            if (args.length > 0 && sub.equals("balance")) {
                p.sendMessage("§6Backup balance: §f" + fmt(store.ledgerBalance(p.getUniqueId()))
                        + "§6 — the backup market is closed (it has moved to Argutus Market); recorded credit stays on the books.");
            } else {
                p.sendMessage(CLOSED_MESSAGE);
            }
            return true;
        }
        String gate = gateError(p);
        if (gate != null) { p.sendMessage(gate); return true; }
        if (args.length == 0 && hub != null) { hub.openMarket(p); return true; }
        switch (sub) {
            case "balance" -> {
                // §51.7: while Divinity is up, modded trades settle in real money — the balance that matters is the Vault one.
                if (manager.marketPrices().marketLive()) {
                    var eco = manager.economy();
                    if (eco != null) p.sendMessage("§6Balance: §f" + fmt(eco.getBalance(p)) + "§6 — modded-item backup trades settle in real money while DivinityEconomy is live.");
                    else p.sendMessage("§cNo economy is available right now.");
                } else {
                    p.sendMessage("§6Backup balance: §f" + fmt(store.ledgerBalance(p.getUniqueId()))
                            + "§6 — settles into your real balance when DivinityEconomy returns.");
                }
            }
            case "info" -> info(p, store, args);
            case "buy" -> buy(p, store, args);
            case "sell" -> sell(p, store, args);
            default -> p.sendMessage("§eUsage: /backupmarket balance | info <item> | buy <item> <qty> | sell <item> <qty> | sell hand");
        }
        return true;
    }

    private void info(Player p, PriceBackupStore store, String[] args) {
        if (args.length < 2) { p.sendMessage("§eUsage: /backupmarket info <item>"); return; }
        String key = com.argutus.npcs.logic.ItemKeys.keyOf(args[1]);
        String gate = itemGateError(key);
        if (gate != null) { p.sendMessage(gate); return; }
        Double quote = store.mimicPrice(key);
        if (quote == null) { p.sendMessage("§cNo backup price for " + key + " — it is not in the last market snapshot."); return; }
        var hook = manager.marketPrices();
        p.sendMessage("§6" + key + "§e — backup stock §f" + (long) Math.floor(store.shadowQty(key))
                + "§e, buy §f" + fmt(BackupMarketMath.playerBuyUnit(quote, hook.buyScale()))
                + "§e, sell §f" + fmt(BackupMarketMath.playerSellUnit(quote, hook.sellScale())) + "§e (shadow price, moves as the backup trades).");
    }

    private void buy(Player p, PriceBackupStore store, String[] args) {
        if (!marketEnabled()) { p.sendMessage(CLOSED_MESSAGE); return; } // §51.8: the choke point — text and GUI doors both execute here
        if (args.length < 3) { p.sendMessage("§eUsage: /backupmarket buy <item> <qty>"); return; }
        String key = com.argutus.npcs.logic.ItemKeys.keyOf(args[1]);
        String gate = itemGateError(key);
        if (gate != null) { p.sendMessage(gate); return; }
        int want = parseQty(args[2]);
        if (want <= 0) { p.sendMessage("§cQuantity must be a positive number."); return; }
        Double quote = store.mimicPrice(key);
        if (quote == null) { p.sendMessage("§c" + key + " is not traded on the backup market (no snapshot entry)."); return; }
        Material mat = Material.matchMaterial(key);
        if (mat == null) { p.sendMessage("§c" + key + " cannot be held as an item."); return; }
        int maxQty = manager.plugin().getConfig().getInt("director.backup-market-max-qty", 640);
        int qty = BackupMarketMath.buyQtyBounded(Math.min(want, maxQty), store.shadowQty(key));
        if (qty <= 0) { p.sendMessage("§cThe backup holds no " + key + " stock right now."); return; }
        // §51.11 (1.5.48): settlement integrates the item's curve over the shadow travel
        // this buy causes (store.buyTotal) — NOT qty × the pre-trade quote, which was
        // the sell→buyback mint. The trade log's unit price is the settled average.
        double cost = store.buyTotal(key, qty, manager.marketPrices().buyScale());
        double unit = qty > 0 ? cost / qty : 0;
        boolean vault = vaultLeg(key);
        if (vault) {
            // §51.7: real-money leg — withdraw first; a failed withdrawal moves nothing.
            var eco = manager.economy();
            if (eco == null) { p.sendMessage("§cNo economy is available right now — the trade cannot settle."); return; }
            var res = eco.withdrawPlayer(p, cost);
            if (res == null || !res.transactionSuccess()) {
                p.sendMessage("§cNot enough money: " + qty + "× " + key + " costs " + fmt(cost)
                        + ", your balance is " + fmt(eco.getBalance(p))
                        + " (short " + fmt(BackupMarketMath.shortfall(eco.getBalance(p), cost)) + ").");
                return;
            }
        } else if (!store.ledgerDebit(p.getUniqueId(), cost)) {
            p.sendMessage("§cNot enough backup credit: " + qty + "× " + key + " costs " + fmt(cost)
                    + ", your balance is " + fmt(store.ledgerBalance(p.getUniqueId()))
                    + " (short " + fmt(BackupMarketMath.shortfall(store.ledgerBalance(p.getUniqueId()), cost))
                    + "). Sell into the backup to earn credit.");
            return;
        }
        store.shadowImport(key, qty);
        var leftover = p.getInventory().addItem(new ItemStack(mat, qty));
        leftover.values().forEach(it -> p.getWorld().dropItemNaturally(p.getLocation(), it));
        double balanceAfter = vault ? manager.economy().getBalance(p) : store.ledgerBalance(p.getUniqueId());
        store.logTrade(new PriceBackupStore.TradeLogEntry(manager.town().dayIndex, p.getName(),
                p.getUniqueId().toString(), key, qty, unit, -cost, balanceAfter));
        store.save();
        p.sendMessage("§aBought " + qty + "× " + key + " for " + fmt(cost) + (vault ? ". Balance: " : " backup credit. Balance: ")
                + fmt(balanceAfter) + ".");
    }

    private void sell(Player p, PriceBackupStore store, String[] args) {
        if (!marketEnabled()) { p.sendMessage(CLOSED_MESSAGE); return; } // §51.8: the choke point — text and GUI doors both execute here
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
            mat = Material.matchMaterial(com.argutus.npcs.logic.ItemKeys.keyOf(args[1]));
            if (mat == null) { p.sendMessage("§cUnknown item: " + args[1]); return; }
            want = parseQty(args[2]);
            if (want <= 0) { p.sendMessage("§cQuantity must be a positive number."); return; }
        }
        // §51.7: the item's identity is its registry key — a vanilla material bridges
        // to the canonical name (byte-identical to the old mat.name() road); a modded
        // material keeps its namespaced key.
        String key = com.argutus.npcs.logic.ItemKeys.keyOf(mat.getKey().toString());
        String gate = itemGateError(key);
        if (gate != null) { p.sendMessage(gate); return; }
        Double quote = store.mimicPrice(key);
        if (quote == null) { p.sendMessage("§c" + key + " is not traded on the backup market (no snapshot entry)."); return; }
        int held = 0;
        for (ItemStack it : p.getInventory().getContents()) if (it != null && it.getType() == mat) held += it.getAmount();
        int maxQty = manager.plugin().getConfig().getInt("director.backup-market-max-qty", 640);
        int qty = Math.min(Math.min(want, held), maxQty);
        if (qty <= 0) { p.sendMessage("§cYou hold no " + key + "."); return; }
        double unit = BackupMarketMath.playerSellUnit(quote, manager.marketPrices().sellScale());
        double cap = manager.plugin().getConfig().getDouble("director.backup-market-daily-sell-cap", 400);
        double headroom = BackupMarketMath.sellCreditHeadroom(store.soldToday(p.getUniqueId(), manager.town().dayIndex), cap);
        qty = BackupMarketMath.sellQtyUnderCap(qty, unit, headroom);
        if (qty <= 0) { p.sendMessage("§cDaily backup sell cap reached (" + fmt(cap) + " credit/day). Try again tomorrow."); return; }
        boolean vault = vaultLeg(key);
        var eco = vault ? manager.economy() : null;
        if (vault && eco == null) { p.sendMessage("§cNo economy is available right now — the trade cannot settle."); return; }
        if (!BuildEngine.consume(p.getInventory(), mat, qty)) { p.sendMessage("§cCould not take the items — sale cancelled."); return; }
        // §51.11 (1.5.48): settlement integrates the curve over the shadow travel this
        // sale causes (store.sellTotal) — NOT qty × the pre-trade quote. The cap slicing
        // above still ran on the flat quote, so the settled credit lands ≤ the flat
        // estimate and the cap still binds as a maximum; addSoldToday below is fed
        // this SETTLED credit, and the log's unit price is the settled average.
        double credit = store.sellTotal(key, qty, manager.marketPrices().sellScale());
        double settledUnit = qty > 0 ? credit / qty : 0;
        if (vault) {
            var res = eco.depositPlayer(p, credit);
            if (res == null || !res.transactionSuccess()) {
                // The deposit failed after the items were taken — hand them straight back.
                p.getInventory().addItem(new ItemStack(mat, qty));
                p.sendMessage("§cThe payment failed — sale cancelled, items returned.");
                return;
            }
        } else {
            store.ledgerCredit(p.getUniqueId(), credit);
        }
        store.addSoldToday(p.getUniqueId(), manager.town().dayIndex, credit);
        store.shadowExport(key, qty);
        double balanceAfter = vault ? eco.getBalance(p) : store.ledgerBalance(p.getUniqueId());
        store.logTrade(new PriceBackupStore.TradeLogEntry(manager.town().dayIndex, p.getName(),
                p.getUniqueId().toString(), key, qty, settledUnit, credit, balanceAfter));
        store.save();
        p.sendMessage("§aSold " + qty + "× " + key + " for " + fmt(credit) + (vault ? ". Balance: " : " backup credit. Balance: ")
                + fmt(balanceAfter) + ".");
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
        } else if (args.length == 2 && marketEnabled() && (args[0].equalsIgnoreCase("info") || args[0].equalsIgnoreCase("buy") || args[0].equalsIgnoreCase("sell"))) {
            // §51.7: offer the tradeable keys this mode may trade — everything during
            // an outage, modded keys only while Divinity is live.
            boolean live = manager.marketPrices().marketLive();
            String pre = args[1].toUpperCase(Locale.ROOT);
            for (String key : manager.priceBackup().tradeableKeys()) {
                if (live && !com.argutus.npcs.logic.ItemKeys.isModdedKey(key)) continue;
                if (key.toUpperCase(Locale.ROOT).startsWith(pre)) out.add(key);
            }
            if (args[0].equalsIgnoreCase("sell") && "hand".startsWith(args[1].toLowerCase(Locale.ROOT))) out.add("hand");
        }
        return out;
    }
}
