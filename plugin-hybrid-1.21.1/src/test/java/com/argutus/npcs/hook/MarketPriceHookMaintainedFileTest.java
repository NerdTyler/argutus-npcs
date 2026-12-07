package com.argutus.npcs.hook;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §51.9 (1.5.44) — the MarketPriceHook maintained-file fallback. Every live
 * input is injected (presence / freshness window / clock), so the three-state
 * source machine is pinned without a server: plugin ABSENT + fresh file
 * serves the table; ABSENT + stale (or missing) serves nothing; a
 * present-but-DISABLED plugin never touches the file; an ENABLED plugin
 * ignores file age entirely (today's path, bit for bit). Source transitions
 * log exactly once each.
 */
class MarketPriceHookMaintainedFileTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final long MIN = 60_000L;

    @TempDir Path tmp;

    private File marketFile;
    private File configFile;
    private final AtomicReference<MarketPriceHook.DivinityPresence> presence = new AtomicReference<>();
    private final AtomicInteger freshMinutes = new AtomicInteger(10);
    private final AtomicLong clock = new AtomicLong(T0);
    private final List<String> logs = new ArrayList<>();
    private MarketPriceHook hook;

    @BeforeEach void setUp() throws Exception {
        Path dir = tmp.resolve("DivinityEconomy");
        Files.createDirectories(dir);
        marketFile = dir.resolve("materials.yml").toFile();
        configFile = dir.resolve("config.yml").toFile();
        Files.writeString(marketFile.toPath(), """
                DIAMOND:
                  PRICE: 120.5
                  QUANTITY: 40
                  ELASTICITY: 0.5
                  ALLOWED: true
                IRON_INGOT:
                  PRICE: 8.25
                  QUANTITY: 300
                  ELASTICITY: 0.5
                  ALLOWED: true
                BEDROCK:
                  PRICE: 999.0
                  QUANTITY: 1
                  ELASTICITY: 0.5
                  ALLOWED: false
                """);
        assertTrue(marketFile.setLastModified(T0));
        clock.set(T0);
        freshMinutes.set(10);
        presence.set(MarketPriceHook.DivinityPresence.ABSENT);
        logs.clear();

        Logger logger = Logger.getLogger("mph-test-" + System.nanoTime());
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { logs.add(r.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        hook = new MarketPriceHook(logger, marketFile, configFile, presence::get, freshMinutes::get, clock::get);
    }

    // ---------------------------------------------------------- maintained-file serves

    @Test void absentPlusFreshFileServesTheTable() {
        assertTrue(hook.marketLive());
        assertEquals(MarketPriceHook.TableSource.MAINTAINED_FILE, hook.tableSource());
        assertEquals(120.5, hook.priceFor("diamond"));
        assertEquals(8.25, hook.priceFor("IRON_INGOT"));
        assertNull(hook.priceFor("bedrock"), "ALLOWED=false stays excluded on the maintained path");
        assertEquals(2, hook.entries().size());
        assertTrue(hook.attemptConnect());
        assertTrue(hook.isConnected());
    }

    @Test void absentPlusStaleFileServesNothing() {
        clock.set(T0 + 61 * MIN); // the 10-minute window is long past
        assertFalse(hook.marketLive());
        assertEquals(MarketPriceHook.TableSource.NONE, hook.tableSource());
        assertNull(hook.priceFor("diamond"));
        assertTrue(hook.entries().isEmpty());
        assertFalse(hook.attemptConnect());
        assertFalse(hook.isConnected());
    }

    @Test void absentPlusMissingFileServesNothing() {
        assertTrue(marketFile.delete());
        assertFalse(hook.marketLive());
        assertNull(hook.priceFor("diamond"));
        assertTrue(hook.entries().isEmpty());
    }

    @Test void freshnessWindowBoundaryIsInclusive() {
        clock.set(T0 + 10 * MIN); // exactly at the window edge — still fresh
        assertTrue(hook.marketLive());
        clock.set(T0 + 10 * MIN + 1); // one millisecond past — stale
        assertFalse(hook.marketLive());
    }

    // ---------------------------------------------------------- plugin-present paths unchanged

    @Test void disabledPluginNeverUsesTheFile() {
        presence.set(MarketPriceHook.DivinityPresence.DISABLED); // fresh file, plugin present but off
        assertFalse(hook.marketLive(), "a disabled plugin's frozen file must NOT come back to life (§50 doctrine)");
        assertEquals(MarketPriceHook.TableSource.NONE, hook.tableSource());
        assertNull(hook.priceFor("diamond"));
        assertTrue(hook.entries().isEmpty());
    }

    @Test void enabledPluginIgnoresFileAge() {
        presence.set(MarketPriceHook.DivinityPresence.ENABLED);
        clock.set(T0 + 10_000 * MIN); // ancient file — Divinity's own saves are its own business
        assertTrue(hook.marketLive());
        assertEquals(MarketPriceHook.TableSource.DIVINITY, hook.tableSource());
        assertEquals(120.5, hook.priceFor("diamond"));
        assertEquals(2, hook.entries().size());
    }

    @Test void enabledPluginWithoutFileIsLiveButUnpriced() {
        presence.set(MarketPriceHook.DivinityPresence.ENABLED);
        assertTrue(marketFile.delete());
        assertTrue(hook.marketLive());
        assertNull(hook.priceFor("diamond"));
        assertTrue(hook.entries().isEmpty());
        assertFalse(hook.attemptConnect(), "nothing parsed yet — today's connect verdict");
    }

    // ---------------------------------------------------------- transition logging

    private long sourceLogLines() {
        return logs.stream().filter(m -> m != null && m.contains("market table source:")).count();
    }

    private String lastSourceLine() {
        return logs.stream().filter(m -> m != null && m.contains("market table source:"))
                .reduce((a, b) -> b).orElse("");
    }

    @Test void transitionsLogOncePerChangeNotPerRead() {
        // maintained-file: many reads, one line
        hook.marketLive(); hook.priceFor("diamond"); hook.entries(); hook.marketLive();
        assertEquals(1, sourceLogLines());
        assertTrue(lastSourceLine().endsWith("maintained-file"), lastSourceLine());

        // the file goes stale: one "none" line, then silence
        clock.set(T0 + 61 * MIN);
        hook.marketLive(); hook.marketLive(); hook.priceFor("diamond");
        assertEquals(2, sourceLogLines());
        assertTrue(lastSourceLine().endsWith("none"), lastSourceLine());

        // Argutus refreshes the export: back to maintained-file, one line
        assertTrue(marketFile.setLastModified(clock.get()));
        hook.marketLive(); hook.marketLive();
        assertEquals(3, sourceLogLines());
        assertTrue(lastSourceLine().endsWith("maintained-file"), lastSourceLine());

        // Divinity returns: one "divinity" line
        presence.set(MarketPriceHook.DivinityPresence.ENABLED);
        hook.marketLive(); hook.marketLive();
        assertEquals(4, sourceLogLines());
        assertTrue(lastSourceLine().endsWith("divinity"), lastSourceLine());

        // Divinity disabled again (file still fresh, plugin PRESENT): none — the file is not consulted
        presence.set(MarketPriceHook.DivinityPresence.DISABLED);
        hook.marketLive(); hook.marketLive();
        assertEquals(5, sourceLogLines());
        assertTrue(lastSourceLine().endsWith("none"), lastSourceLine());
    }

    // ---------------------------------------------------------- shipped config

    @Test void shippedConfigCarriesTheFreshnessDefault() throws Exception {
        try (var in = Objects.requireNonNull(getClass().getResourceAsStream("/config.yml"))) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            assertEquals(10, y.getInt("market-price.maintained-file-fresh-minutes", -1),
                    "config.yml must ship the §51.9 key at its documented default");
        }
    }
}
