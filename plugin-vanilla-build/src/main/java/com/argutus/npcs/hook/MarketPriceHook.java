package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * §50/§51 (1.5.15) — the DivinityEconomy market seam.
 *
 * ACCESS ROUTE: DivinityEconomy ships no manager API this layer
 * can bind to (its jar is not in the build environment and the
 * NPCs tree takes no compile dependency on third-party plugins),
 * so the seam reads DivinityEconomy's OWN data files, read-only:
 *
 *   <plugins>/DivinityEconomy/materials.yml — per-material
 *       PRICE / QUANTITY / ELASTICITY / ALLOWED, the live V2
 *       (Elasticity) market table Divinity itself trades from
 *       (1531 items at the 2026-11-29 boot). The file is
 *       re-read whenever its mtime moves; the Director passes
 *       that consume prices run hours apart, so a price is
 *       never staler than Divinity's own last save.
 *   <plugins>/DivinityEconomy/config.yml — the buy/sell price
 *       scales §51 applies to player trades, when present.
 *
 * LIVENESS is the PLUGIN's state, never the file's: a disabled
 * DivinityEconomy leaves its data folder behind with frozen
 * prices, and §50's fallback (and §51's player market) must
 * engage exactly then. marketLive() = the plugin is present
 * AND enabled. While it is down this hook serves nothing and
 * the price backup takes over — absence is the fallback's
 * normal state, never a hard failure.
 *
 * §51.9 (1.5.44) — THE MAINTAINED-FILE FALLBACK. The doctrine
 * above governs a plugin that is PRESENT (enabled or disabled).
 * A plugin that is ABSENT — removed outright, as in the
 * ArgutusMarket standalone migration — is a different world:
 * ArgutusMarket maintains a Divinity-format export at this
 * hook's own file path (materials.yml, refreshed on its
 * snapshot cadence), so the table on disk is LIVE data with no
 * DivinityEconomy behind it. When the plugin is absent and
 * the file's mtime is fresh (within
 * `market-price.maintained-file-fresh-minutes`, default 10),
 * the file's table is served exactly as the Divinity-live
 * table is. When the file goes stale — nothing is maintaining
 * it — the hook reverts to serving nothing and §50's snapshot
 * book carries prices, exactly as before. The source state
 * (divinity / maintained-file / none) is logged once per
 * transition at INFO.
 */
public final class MarketPriceHook implements RetryableHook {

    /** One material's live market state, straight from DivinityEconomy's table. */
    public record MarketEntry(double price, double quantity, double elasticity) {}

    /** §51.9: DivinityEconomy's presence, in the three states the source machine distinguishes. */
    enum DivinityPresence { ABSENT, DISABLED, ENABLED }

    /** §51.9: where the live table comes from right now. The label is the logged form. */
    enum TableSource {
        DIVINITY("divinity"), MAINTAINED_FILE("maintained-file"), NONE("none");
        private final String label;
        TableSource(String label) { this.label = label; }
        String label() { return label; }
    }

    private final Logger logger;
    private final File marketFile;
    private final File configFile;
    private final Supplier<DivinityPresence> presence;
    private final IntSupplier freshMinutes;
    private final LongSupplier clock;
    private Map<String, MarketEntry> entries = Map.of();
    private long marketMtime = -1;
    private long configMtime = -1;
    private boolean parsedOnce;
    private double buyScale = 1.0;
    private double sellScale = 1.0;
    private TableSource loggedSource;

    public MarketPriceHook(JavaPlugin host) {
        this(host.getLogger(),
                new File(new File(host.getDataFolder().getParentFile(), "DivinityEconomy"), "materials.yml"),
                new File(new File(host.getDataFolder().getParentFile(), "DivinityEconomy"), "config.yml"),
                MarketPriceHook::presenceNow,
                () -> host.getConfig().getInt("market-price.maintained-file-fresh-minutes", 10),
                System::currentTimeMillis);
    }

    /** Seam constructor (tests): every live input injected, no Bukkit statics touched. */
    MarketPriceHook(Logger logger, File marketFile, File configFile,
                    Supplier<DivinityPresence> presence, IntSupplier freshMinutes, LongSupplier clock) {
        this.logger = logger;
        this.marketFile = marketFile;
        this.configFile = configFile;
        this.presence = presence;
        this.freshMinutes = freshMinutes;
        this.clock = clock;
    }

    // ------------------------------------------------------------ liveness

    /**
     * The §50/§51 availability signal: a live market table exists —
     * DivinityEconomy present AND enabled (§50 as always), or, with
     * the plugin ABSENT, a maintained materials.yml still fresh
     * (§51.9). A present-but-disabled plugin is never live.
     */
    public boolean marketLive() {
        return tableSource() != TableSource.NONE;
    }

    /**
     * The current table source, logging each transition once at INFO
     * ("market table source: divinity / maintained-file / none").
     */
    TableSource tableSource() {
        DivinityPresence p = presence.get();
        TableSource s;
        if (p == DivinityPresence.ENABLED) {
            s = TableSource.DIVINITY;
        } else if (p == DivinityPresence.ABSENT && maintainedFileFresh()) {
            s = TableSource.MAINTAINED_FILE;
        } else {
            s = TableSource.NONE;
        }
        if (s != loggedSource) {
            loggedSource = s;
            logger.info("ArgutusNpcs market table source: " + s.label());
        }
        return s;
    }

    /** §51.9 freshness: the table file exists and was written within the configured window. */
    private boolean maintainedFileFresh() {
        if (!marketFile.isFile()) return false;
        long windowMs = Math.max(0, freshMinutes.getAsInt()) * 60_000L;
        return clock.getAsLong() - marketFile.lastModified() <= windowMs;
    }

    private static DivinityPresence presenceNow() {
        Plugin p = divinityPlugin();
        if (p == null) return DivinityPresence.ABSENT;
        return p.isEnabled() ? DivinityPresence.ENABLED : DivinityPresence.DISABLED;
    }

    private static Plugin divinityPlugin() {
        Plugin p = Bukkit.getPluginManager().getPlugin("DivinityEconomy");
        if (p != null) return p;
        for (Plugin q : Bukkit.getPluginManager().getPlugins()) {
            if (q.getName().equalsIgnoreCase("DivinityEconomy")) return q;
        }
        return null;
    }

    // ------------------------------------------------------------ names

    /**
     * Item names onto Divinity's table: Bukkit's generic WOOL has
     * no entry there while WHITE_WOOL does (verified 2026-11-29) —
     * the one mapping the verified sample forces; everything else
     * is the upper-cased material name.
     */
    public static String canonical(String item) {
        if (item == null) return "";
        String u = item.trim().toUpperCase(Locale.ROOT);
        return "WOOL".equals(u) ? "WHITE_WOOL" : u;
    }

    // ------------------------------------------------------------ prices

    /** The live price of one item, or null — market down, or the item unpriced / not ALLOWED there. */
    public Double priceFor(String item) {
        if (!marketLive()) return null;
        refresh();
        MarketEntry e = entries.get(canonical(item));
        return e == null ? null : e.price();
    }

    /** The live market table (canonical keys) — the daily snapshot's source; empty while the market is down. */
    public Map<String, MarketEntry> entries() {
        if (!marketLive()) return Map.of();
        refresh();
        return entries;
    }

    /** Divinity's buy price scale for §51 player trades (1.0 when its config doesn't carry one). */
    public double buyScale() { refreshScales(); return buyScale; }

    /** Divinity's sell price scale for §51 player trades (1.0 when its config doesn't carry one). */
    public double sellScale() { refreshScales(); return sellScale; }

    // ------------------------------------------------------------ file reading

    private void refresh() {
        if (!marketFile.isFile()) { entries = Map.of(); marketMtime = -1; return; }
        long mt = marketFile.lastModified();
        if (mt == marketMtime && parsedOnce) return;
        try {
            Map<String, MarketEntry> parsed = parse(YamlConfiguration.loadConfiguration(marketFile));
            if (!parsed.isEmpty()) {
                entries = parsed;
                marketMtime = mt;
                parsedOnce = true;
            }
        } catch (RuntimeException tornRead) {
            // Divinity mid-save: keep the last good table; the next pass re-reads.
        }
    }

    /**
     * Tolerant parse of the market table: materials may sit under
     * a `materials:` section (or `market:` / `items:` / `prices:`)
     * or at the root, and field names are matched case-insensitively
     * (PRICE / price / Price). An entry needs a PRICE; ALLOWED=false
     * excludes it; QUANTITY / ELASTICITY default to 0.
     */
    static Map<String, MarketEntry> parse(YamlConfiguration y) {
        ConfigurationSection root = y.getConfigurationSection("materials");
        if (root == null) root = y.getConfigurationSection("market");
        if (root == null) root = y.getConfigurationSection("items");
        if (root == null) root = y.getConfigurationSection("prices");
        if (root == null) root = y;
        Map<String, MarketEntry> out = new LinkedHashMap<>();
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) continue;
            Double price = num(s, "PRICE");
            if (price == null) continue;
            Boolean allowed = bool(s, "ALLOWED");
            if (Boolean.FALSE.equals(allowed)) continue;
            Double qty = num(s, "QUANTITY");
            Double elas = num(s, "ELASTICITY");
            out.put(key.toUpperCase(Locale.ROOT),
                    new MarketEntry(price, qty == null ? 0 : qty, elas == null ? 0 : elas));
        }
        return out;
    }

    private void refreshScales() {
        if (!configFile.isFile()) return;
        long mt = configFile.lastModified();
        if (mt == configMtime) return;
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(configFile);
            Double buy = findScale(y, "buy-scale", "buyscale", "buy_scale", "buy-multiplier", "buy-price-scale");
            Double sell = findScale(y, "sell-scale", "sellscale", "sell_scale", "sell-multiplier", "sell-price-scale");
            if (buy != null) buyScale = buy;
            if (sell != null) sellScale = sell;
            configMtime = mt;
        } catch (RuntimeException tornRead) {
            // Keep the last scales; retried on the next mtime move.
        }
    }

    /** Depth-first search for a scale key anywhere in Divinity's config (its layout is its own). */
    private static Double findScale(ConfigurationSection root, String... names) {
        for (String path : root.getKeys(true)) {
            String leaf = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            for (String n : names) {
                if (leaf.equals(n)) {
                    Object v = root.get(path);
                    if (v instanceof Number num) return num.doubleValue();
                }
            }
        }
        return null;
    }

    private static Double num(ConfigurationSection s, String field) {
        for (String k : s.getKeys(false)) {
            if (k.equalsIgnoreCase(field)) {
                Object v = s.get(k);
                return v instanceof Number n ? n.doubleValue() : null;
            }
        }
        return null;
    }

    private static Boolean bool(ConfigurationSection s, String field) {
        for (String k : s.getKeys(false)) {
            if (k.equalsIgnoreCase(field)) {
                Object v = s.get(k);
                return v instanceof Boolean b ? b : null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ RetryableHook

    @Override public String hookName() { return "DivinityEconomy-Market"; }

    @Override public boolean attemptConnect() {
        if (!marketLive()) return false;
        refresh();
        return parsedOnce;
    }

    @Override public boolean isConnected() { return marketLive() && parsedOnce; }

    /** Absence is the price fallback's normal state — never a hard failure. */
    @Override public boolean isHardFailed() { return false; }
}
