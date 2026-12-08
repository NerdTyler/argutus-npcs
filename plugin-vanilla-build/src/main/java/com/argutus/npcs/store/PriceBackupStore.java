package com.argutus.npcs.store;

import com.argutus.npcs.logic.BackupMarketMath;
import com.argutus.npcs.logic.PriceMath;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * §50/§51 (1.5.15) — the price backup store (price-backup.yml).
 *
 * Tyler's orders 2026-11-29 11:47 + 11:49 EST: keep a daily
 * backup of DivinityEconomy's market that MIMICS the market
 * while it is down, and let players trade against that backup.
 *
 * Three books live here:
 *
 *  1. SNAPSHOTS — once per 04:00 full cycle (when Divinity is
 *     reachable) the whole ALLOWED market table (PRICE /
 *     QUANTITY / ELASTICITY per material) is copied in,
 *     day-stamped, rolling retention of director.price-backup-days.
 *     A missed day keeps the previous snapshot.
 *
 *  2. THE SHADOW — per-item shadow quantities seeded from the
 *     newest snapshot's QUANTITY. While the market is down,
 *     prices are quoted off PriceMath's anchored V2-elasticity
 *     curve over this shadow, and every §50 Director trade and
 *     §51 player trade moves it: imports and player buys draw
 *     it down (scarcity), exports and player sells add to it
 *     (glut). A fresh snapshot reseeds it — the resync rule.
 *
 *  3. THE §51 LEDGER — per-player backup-market balances for
 *     the current outage period. With DivinityEconomy down,
 *     Vault has NO economy provider (Divinity IS the provider),
 *     so real balances are unreachable and trades settle here:
 *     credits from sales, debits from buys, never negative.
 *     On recovery each positive balance deposits into the
 *     player's real Vault balance exactly once (the settled
 *     set is per player per outage period) and zeroes here.
 *     Every player trade is also written to the persisted
 *     trade log, and per-player daily sell-credit is tracked
 *     for the §51 cap.
 *
 *  4. THE §51.7 REFERENCE BOOK (1.5.38) — prices for the items
 *     Divinity never carries: modded items, keyed by registry
 *     key (ItemKeys). The basis is the config table
 *     price-backup.reference-prices, or — for any modded item
 *     not listed — the flat SCRAP default
 *     price-backup.default-reference-price (1.0: deliberately
 *     ungenerous, a floor to start from, never a money printer).
 *     Each reference item carries its own shadow quantity,
 *     seeded at REFERENCE_SEED_QTY, and quotes through the
 *     same anchored mimic curve as snapshot items — as the
 *     item actually trades, its price moves with the book.
 *     The manager injects the config basis (setReferenceBasis)
 *     at startup and on the daily snapshot pass; the book
 *     persists here so the backup carries it like the rest.
 *     Namespace-agnostic: any non-minecraft registry key
 *     resolves through this book with no code or config change.
 *
 * Absent-safe throughout: a missing file or key loads as the
 * empty book, exactly like the §49 annex queue's discipline.
 * The snapshot half of this store is available to future price
 * consumers; §50/§51 are its only readers in this build.
 */
public final class PriceBackupStore {

    /** One material's snapshotted market state. */
    public record PricePoint(double price, double quantity, double elasticity) {}

    /** One day's whole market table. */
    public record Snapshot(long day, Map<String, PricePoint> entries) {}

    /** One §51 player trade, as written to the persisted trade log. */
    public record TradeLogEntry(long day, String player, String playerId, String item,
                                int qty, double unitPrice, double delta, double balanceAfter) {}

    /** The trade log is evidence, not an archive: the newest entries are kept. */
    public static final int TRADE_LOG_KEEP = 500;

    private final File file;
    private final List<Snapshot> snapshots = new ArrayList<>();
    private long shadowSeedDay = -1;
    private final Map<String, Double> shadow = new LinkedHashMap<>();
    private long outagePeriod = 0;
    private boolean outageActive = false;
    private final Map<UUID, Double> ledger = new LinkedHashMap<>();
    private final Set<String> settled = new HashSet<>();
    private long soldDay = -1;
    private final Map<UUID, Double> soldToday = new HashMap<>();
    private final List<TradeLogEntry> tradeLog = new ArrayList<>();
    // §51.7 (1.5.38): the reference book — modded items by registry key.
    private final Map<String, Double> referencePrices = new LinkedHashMap<>();
    private double defaultReferencePrice = 1.0;
    private final Map<String, Double> referenceShadow = new LinkedHashMap<>();

    /** §51.7: a reference item's shadow seeds here — its quote at the seed IS its basis price, exactly like a snapshot anchor. */
    public static final double REFERENCE_SEED_QTY = 100.0;

    /** §51.7: the elasticity reference items ride (no Divinity row exists to read one from; the curve's shape is the market's own). */
    public static final double REFERENCE_ELASTICITY = 0.5;

    public PriceBackupStore(File dataFolder) {
        this.file = new File(dataFolder, "price-backup.yml");
    }

    // ------------------------------------------------------------ snapshots

    public Snapshot latest() {
        return snapshots.isEmpty() ? null : snapshots.get(snapshots.size() - 1);
    }

    public List<Snapshot> snapshots() { return List.copyOf(snapshots); }

    /** Record a day's snapshot (same-day replaces) and reseed the shadow from the newest — the resync rule. */
    public void recordSnapshot(long day, Map<String, PricePoint> entries, int retentionDays) {
        snapshots.removeIf(s -> s.day() == day);
        snapshots.add(new Snapshot(day, new LinkedHashMap<>(entries)));
        snapshots.sort(Comparator.comparingLong(Snapshot::day));
        int keep = Math.max(1, retentionDays);
        while (snapshots.size() > keep) snapshots.remove(0);
        reseedShadow();
    }

    /** Shadow := the newest snapshot's quantities. Live prices win on recovery; the next snapshot calls this. */
    public void reseedShadow() {
        shadow.clear();
        Snapshot s = latest();
        shadowSeedDay = s == null ? -1 : s.day();
        if (s != null) s.entries().forEach((k, v) -> shadow.put(k, v.quantity()));
    }

    private void ensureShadowSeeded() {
        Snapshot s = latest();
        if (s != null && shadowSeedDay != s.day()) reseedShadow();
    }

    // ------------------------------------------------------------ shadow pricing (§50 fallback + §51 quotes)

    /** Whether the newest snapshot knows this (canonical) item at all — §51 trades nothing else. Modded keys (§51.7) always have the reference book. */
    public boolean hasEntry(String canonicalItem) {
        if (com.argutus.npcs.logic.ItemKeys.isModdedKey(canonicalItem)) return true;
        Snapshot s = latest();
        return s != null && s.entries().containsKey(canonicalItem);
    }

    /** The mimic price for one item key, or null when the backup knows no price for it (flat basis is the caller's last resort). Modded keys price from the reference book. */
    public Double mimicPrice(String canonicalItem) {
        if (com.argutus.npcs.logic.ItemKeys.isModdedKey(canonicalItem)) return referencePrice(canonicalItem);
        Snapshot s = latest();
        if (s == null) return null;
        PricePoint p = s.entries().get(canonicalItem);
        if (p == null) return null;
        ensureShadowSeeded();
        double q = shadow.getOrDefault(canonicalItem, p.quantity());
        return PriceMath.mimicPrice(p.price(), p.quantity(), q, p.elasticity());
    }

    /**
     * §51.11 (1.5.48): one item's anchored curve — the identical anchors
     * {@link #mimicPrice} evaluates (snapshot entry for vanilla keys;
     * reference basis + REFERENCE_SEED_QTY + REFERENCE_ELASTICITY for
     * modded keys) plus the item's CURRENT shadow quantity.
     */
    public record Curve(double anchorPrice, double anchorQty, double elasticity, double shadowQty) {}

    /**
     * §51.11 (1.5.48): the curve {@link #mimicPrice} prices off, for one
     * item key — null exactly when mimicPrice(key) is null.
     */
    public Curve curve(String canonicalItem) {
        if (com.argutus.npcs.logic.ItemKeys.isModdedKey(canonicalItem)) {
            Double basis = referenceBasis(canonicalItem);
            if (basis == null) return null;
            double q = referenceShadow.getOrDefault(canonicalItem, REFERENCE_SEED_QTY);
            return new Curve(basis, REFERENCE_SEED_QTY, REFERENCE_ELASTICITY, q);
        }
        Snapshot s = latest();
        if (s == null) return null;
        PricePoint p = s.entries().get(canonicalItem);
        if (p == null) return null;
        ensureShadowSeeded();
        double q = shadow.getOrDefault(canonicalItem, p.quantity());
        return new Curve(p.price(), p.quantity(), p.elasticity(), q);
    }

    /**
     * §51.11 (1.5.48): what a player BUY of qty units settles for — the
     * integral of the item's own anchored curve over the shadow travel
     * the buy causes, with Divinity's buy scale applied to the
     * integrated total exactly as it was applied to the flat unit
     * before. This is the production settlement path
     * BackupMarketCommands.buy runs; the shadow itself still moves
     * via shadowImport after payment, exactly as before.
     *
     * The settlement travel is UN-floored (shadow − qty, possibly
     * ≤ 0): a book-draining buy prices its FULL quantity — the
     * integral runs below the shadow floor (finite and exact for
     * e&lt;1; PriceMath clamps the lower bound for e≥1), exactly as
     * Market §M23. Only the settlement sees the full travel; the
     * shadow STATE still floors at PriceMath.SHADOW_FLOOR when
     * shadowImport moves it. (Pricing the floored travel instead
     * would leak at the boundary: at the reference seed the buy
     * would price 99 of its 100 units of travel — 1,800, not
     * 2,000 — while the sell-back, starting from the floored
     * shadow, prices all 100 — 1,809.98 back, +9.98 minted.)
     * 0 when the backup knows no curve for the key or qty ≤ 0.
     */
    public double buyTotal(String canonicalItem, int qty, double buyScale) {
        Curve c = curve(canonicalItem);
        if (c == null || qty <= 0) return 0;
        double shadowTo = c.shadowQty() - Math.max(0, qty);
        return PriceMath.integratedTotal(c.anchorPrice(), c.anchorQty(), c.shadowQty(), shadowTo, c.elasticity())
                * Math.max(0, buyScale);
    }

    /**
     * §51.11 (1.5.48): what a player SELL of qty units settles for — the
     * mirror of {@link #buyTotal} over the export travel (current shadow
     * → shadowAfterExport), with Divinity's sell scale applied to the
     * integrated total. The production settlement path
     * BackupMarketCommands.sell runs (and, by construction, the §51.7
     * real-Vault leg for modded items while Divinity is live — it rides
     * these same two methods). 0 when the backup knows no curve for
     * the key or qty ≤ 0.
     */
    public double sellTotal(String canonicalItem, int qty, double sellScale) {
        Curve c = curve(canonicalItem);
        if (c == null || qty <= 0) return 0;
        double shadowTo = PriceMath.shadowAfterExport(c.shadowQty(), qty);
        return PriceMath.integratedTotal(c.anchorPrice(), c.anchorQty(), c.shadowQty(), shadowTo, c.elasticity())
                * Math.max(0, sellScale);
    }

    /** Shadow stock on hand for one item key (0 when unknown) — §51 buys are bounded by it. Modded keys read the reference shadow (seeded until traded). */
    public double shadowQty(String canonicalItem) {
        if (com.argutus.npcs.logic.ItemKeys.isModdedKey(canonicalItem)) {
            return referenceShadow.getOrDefault(canonicalItem, REFERENCE_SEED_QTY);
        }
        Snapshot s = latest();
        if (s == null || !s.entries().containsKey(canonicalItem)) return 0;
        ensureShadowSeeded();
        return shadow.getOrDefault(canonicalItem, s.entries().get(canonicalItem).quantity());
    }

    /** An import (or a player buy) of qty units draws the shadow supply down. */
    public void shadowImport(String canonicalItem, int qty) { adjustShadow(canonicalItem, qty, true); }

    /** An export (or a player sell) of qty units adds to the shadow supply. */
    public void shadowExport(String canonicalItem, int qty) { adjustShadow(canonicalItem, qty, false); }

    private void adjustShadow(String canonicalItem, int qty, boolean draw) {
        if (com.argutus.npcs.logic.ItemKeys.isModdedKey(canonicalItem)) {
            if (qty <= 0) return;
            double cur = referenceShadow.getOrDefault(canonicalItem, REFERENCE_SEED_QTY);
            referenceShadow.put(canonicalItem, draw
                    ? PriceMath.shadowAfterImport(cur, qty)
                    : PriceMath.shadowAfterExport(cur, qty));
            return;
        }
        Snapshot s = latest();
        if (s == null || qty <= 0 || !s.entries().containsKey(canonicalItem)) return;
        ensureShadowSeeded();
        double cur = shadow.getOrDefault(canonicalItem, s.entries().get(canonicalItem).quantity());
        shadow.put(canonicalItem, draw
                ? PriceMath.shadowAfterImport(cur, qty)
                : PriceMath.shadowAfterExport(cur, qty));
    }

    // ------------------------------------------------------------ the reference book (§51.7, 1.5.38)

    /**
     * Inject the config basis: the reference table (registry key →
     * price) and the flat scrap default for unlisted modded items.
     * Keys normalize through ItemKeys; only modded keys are kept —
     * a vanilla item named here is Divinity's and the snapshot's
     * business, never this book's. Non-positive prices are dropped
     * (a listed 0 would be a silent gift shop; the item then falls
     * to the default like any unlisted one).
     */
    public void setReferenceBasis(Map<String, Double> table, double defaultPrice) {
        referencePrices.clear();
        if (table != null) table.forEach((k, v) -> {
            String key = com.argutus.npcs.logic.ItemKeys.keyOf(k);
            if (com.argutus.npcs.logic.ItemKeys.isModdedKey(key) && v != null && v > 0) referencePrices.put(key, v);
        });
        defaultReferencePrice = Math.max(0, defaultPrice);
    }

    /** Whether this book can price a modded item at all (a listed table or a positive scrap default). */
    public boolean hasReferenceBasis() {
        return defaultReferencePrice > 0 || !referencePrices.isEmpty();
    }

    /** The basis price of one modded key: its table price, or the scrap default when unlisted. Null for vanilla keys. */
    public Double referenceBasis(String key) {
        if (!com.argutus.npcs.logic.ItemKeys.isModdedKey(key)) return null;
        return referencePrices.getOrDefault(key, defaultReferencePrice);
    }

    /**
     * The reference quote for one modded key: its basis through the
     * anchored mimic curve over its own shadow — at the seed the
     * quote IS the basis; buys draw the shadow down (price rises),
     * sells add to it (price falls), exactly as snapshot items move.
     * Null for vanilla keys (their tiers are live → snapshot).
     */
    public Double referencePrice(String key) {
        Double basis = referenceBasis(key);
        if (basis == null) return null;
        double q = referenceShadow.getOrDefault(key, REFERENCE_SEED_QTY);
        return PriceMath.mimicPrice(basis, REFERENCE_SEED_QTY, q, REFERENCE_ELASTICITY);
    }

    /** Every key the backup market can quote: the snapshot's canonical names plus the reference table's registry keys. */
    public List<String> tradeableKeys() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        Snapshot s = latest();
        if (s != null) out.addAll(s.entries().keySet());
        out.addAll(referencePrices.keySet());
        return List.copyOf(out);
    }

    // ------------------------------------------------------------ §51 outage + ledger

    public boolean outageActive() { return outageActive; }

    public long outagePeriod() { return outagePeriod; }

    /**
     * Open a new outage period if none is running (a period with
     * unsettled balances still counts as running — new trades
     * merge into it rather than orphaning unsettled credit).
     * Players start each period at 0: the ledger was zeroed by
     * the previous period's settlement.
     */
    public long beginOutageIfNeeded(long day) {
        if (outageActive) return outagePeriod;
        outageActive = true;
        outagePeriod++;
        soldToday.clear();
        soldDay = day;
        return outagePeriod;
    }

    public double ledgerBalance(UUID player) {
        return ledger.getOrDefault(player, 0.0);
    }

    public void ledgerCredit(UUID player, double amount) {
        ledger.put(player, BackupMarketMath.afterCredit(ledgerBalance(player), amount));
    }

    /** Debit if covered (BackupMarketMath's never-negative rule); false = refused, balance untouched. */
    public boolean ledgerDebit(UUID player, double cost) {
        double bal = ledgerBalance(player);
        if (!BackupMarketMath.canDebit(bal, cost)) return false;
        ledger.put(player, BackupMarketMath.afterDebit(bal, cost));
        return true;
    }

    /** Sell-credit already used by a player on a day (a new day reads as 0). */
    public double soldToday(UUID player, long day) {
        return soldDay == day ? soldToday.getOrDefault(player, 0.0) : 0.0;
    }

    public void addSoldToday(UUID player, long day, double amount) {
        if (soldDay != day) { soldToday.clear(); soldDay = day; }
        soldToday.merge(player, Math.max(0, amount), Double::sum);
    }

    public void logTrade(TradeLogEntry e) {
        tradeLog.add(e);
        while (tradeLog.size() > TRADE_LOG_KEEP) tradeLog.remove(0);
    }

    public List<TradeLogEntry> tradeLog() { return List.copyOf(tradeLog); }

    // ------------------------------------------------------------ §51 settlement

    private String settledKey(UUID player) { return outagePeriod + ":" + player; }

    public boolean isSettled(UUID player) { return settled.contains(settledKey(player)); }

    /** Positive, not-yet-settled balances of the current period — the settlement sweep's work list. */
    public Map<UUID, Double> unsettledBalances() {
        Map<UUID, Double> out = new LinkedHashMap<>();
        ledger.forEach((id, bal) -> {
            if (bal > 0 && !isSettled(id)) out.put(id, bal);
        });
        return out;
    }

    /** Mark one player settled for this period and zero their ledger line. Call ONLY after the Vault deposit succeeded. */
    public void markSettled(UUID player) {
        settled.add(settledKey(player));
        ledger.put(player, 0.0);
    }

    /** Close the outage once every positive balance is settled. */
    public void endOutageIfSettled() {
        if (outageActive && unsettledBalances().isEmpty()) outageActive = false;
    }

    // ------------------------------------------------------------ persistence

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Object> snaps = new ArrayList<>();
        for (Snapshot s : snapshots) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("day", s.day());
            Map<String, Object> es = new LinkedHashMap<>();
            s.entries().forEach((k, v) -> {
                Map<String, Object> em = new LinkedHashMap<>();
                em.put("price", v.price());
                em.put("quantity", v.quantity());
                em.put("elasticity", v.elasticity());
                es.put(k, em);
            });
            sm.put("entries", es);
            snaps.add(sm);
        }
        m.put("snapshots", snaps);
        m.put("shadow-seed-day", shadowSeedDay);
        m.put("shadow", new LinkedHashMap<>(shadow));
        m.put("outage-period", outagePeriod);
        m.put("outage-active", outageActive);
        Map<String, Object> led = new LinkedHashMap<>();
        ledger.forEach((k, v) -> led.put(k.toString(), v));
        m.put("ledger", led);
        m.put("settled", new ArrayList<>(settled));
        m.put("sold-day", soldDay);
        Map<String, Object> st = new LinkedHashMap<>();
        soldToday.forEach((k, v) -> st.put(k.toString(), v));
        m.put("sold-today", st);
        List<Object> log = new ArrayList<>();
        for (TradeLogEntry e : tradeLog) {
            Map<String, Object> em = new LinkedHashMap<>();
            em.put("day", e.day());
            em.put("player", e.player());
            em.put("player-id", e.playerId());
            em.put("item", e.item());
            em.put("qty", e.qty());
            em.put("unit", e.unitPrice());
            em.put("delta", e.delta());
            em.put("balance", e.balanceAfter());
            log.add(em);
        }
        m.put("trade-log", log);
        m.put("reference-prices", new LinkedHashMap<>(referencePrices));
        m.put("default-reference-price", defaultReferencePrice);
        m.put("reference-shadow", new LinkedHashMap<>(referenceShadow));
        return m;
    }

    @SuppressWarnings("unchecked")
    public void fromMap(Map<String, Object> m) {
        snapshots.clear();
        shadow.clear();
        ledger.clear();
        settled.clear();
        soldToday.clear();
        tradeLog.clear();
        referencePrices.clear();
        referenceShadow.clear();
        defaultReferencePrice = 1.0;
        if (m == null) return;
        if (m.get("snapshots") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> sm)) continue;
                long day = sm.get("day") instanceof Number n ? n.longValue() : -1;
                Map<String, PricePoint> es = new LinkedHashMap<>();
                if (sm.get("entries") instanceof Map<?, ?> em) {
                    em.forEach((k, v) -> {
                        if (k instanceof String ks && v instanceof Map<?, ?> vm) {
                            es.put(ks, new PricePoint(dnum(vm.get("price")), dnum(vm.get("quantity")), dnum(vm.get("elasticity"))));
                        }
                    });
                }
                if (day >= 0) snapshots.add(new Snapshot(day, es));
            }
            snapshots.sort(Comparator.comparingLong(Snapshot::day));
        }
        shadowSeedDay = m.get("shadow-seed-day") instanceof Number n ? n.longValue() : -1;
        if (m.get("shadow") instanceof Map<?, ?> sm) {
            sm.forEach((k, v) -> { if (k instanceof String ks && v instanceof Number vn) shadow.put(ks, vn.doubleValue()); });
        }
        outagePeriod = m.get("outage-period") instanceof Number n ? n.longValue() : 0;
        outageActive = Boolean.TRUE.equals(m.get("outage-active"));
        if (m.get("ledger") instanceof Map<?, ?> lm) {
            lm.forEach((k, v) -> {
                if (k instanceof String ks && v instanceof Number vn) {
                    try { ledger.put(UUID.fromString(ks), vn.doubleValue()); } catch (IllegalArgumentException ignored) {}
                }
            });
        }
        if (m.get("settled") instanceof List<?> sl) {
            for (Object o : sl) if (o instanceof String s) settled.add(s);
        }
        soldDay = m.get("sold-day") instanceof Number n ? n.longValue() : -1;
        if (m.get("sold-today") instanceof Map<?, ?> sm2) {
            sm2.forEach((k, v) -> {
                if (k instanceof String ks && v instanceof Number vn) {
                    try { soldToday.put(UUID.fromString(ks), vn.doubleValue()); } catch (IllegalArgumentException ignored) {}
                }
            });
        }
        if (m.get("trade-log") instanceof List<?> tl) {
            for (Object o : tl) {
                if (!(o instanceof Map<?, ?> em)) continue;
                tradeLog.add(new TradeLogEntry(
                        em.get("day") instanceof Number n ? n.longValue() : -1,
                        String.valueOf(em.get("player")),
                        String.valueOf(em.get("player-id")),
                        String.valueOf(em.get("item")),
                        em.get("qty") instanceof Number n ? n.intValue() : 0,
                        dnum(em.get("unit")), dnum(em.get("delta")), dnum(em.get("balance"))));
            }
            while (tradeLog.size() > TRADE_LOG_KEEP) tradeLog.remove(0);
        }
        if (m.get("reference-prices") instanceof Map<?, ?> rm) {
            rm.forEach((k, v) -> { if (k instanceof String ks && v instanceof Number vn) referencePrices.put(ks, vn.doubleValue()); });
        }
        defaultReferencePrice = m.get("default-reference-price") instanceof Number n ? Math.max(0, n.doubleValue()) : 1.0;
        if (m.get("reference-shadow") instanceof Map<?, ?> rsm) {
            rsm.forEach((k, v) -> { if (k instanceof String ks && v instanceof Number vn) referenceShadow.put(ks, vn.doubleValue()); });
        }
    }

    private static double dnum(Object v) { return v instanceof Number n ? n.doubleValue() : 0; }

    public void load() {
        if (!file.exists()) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
            Map<String, Object> m = new LinkedHashMap<>();
            for (String k : y.getKeys(false)) m.put(k, y.get(k));
            fromMap(m);
        } catch (RuntimeException ignored) {
            // A torn or foreign file loads as the empty book — the next snapshot rebuilds it.
        }
    }

    public void save() {
        try {
            YamlConfiguration y = new YamlConfiguration();
            toMap().forEach(y::set);
            AtomicFiles.saveYaml(y, file);
        } catch (Exception ignored) {}
    }
}
