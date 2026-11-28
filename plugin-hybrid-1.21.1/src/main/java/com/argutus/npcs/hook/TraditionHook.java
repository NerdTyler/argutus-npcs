package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFactions' Traditions deed-progress API
 * (Factions 1.6.0): ArgutusFactions#recordTraditionProgress(UUID,
 * String, double, boolean) -> String. NPCs feeds it from the ledgers
 * it owns (ports/ships, caravans, schools). Tolerant: absence returns
 * false and the caller keeps its own ledger line — never faked.
 */
public final class TraditionHook implements RetryableHook {
    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object plugin;
    private Method record;

    public TraditionHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled) never cached; genuine seam failure cached.
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
        if (p == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusFactions not present (yet) - tradition progress stays in the NPCs ledger."); }
            return false;
        }
        if (!p.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusFactions present but not enabled yet - tradition hook will retry."); }
            return false;
        }
        resolved = true;
        try {
            record = p.getClass().getMethod("recordTraditionProgress", UUID.class, String.class, double.class, boolean.class);
            plugin = p; ok = true;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("Factions tradition-progress seam failed (" + e.getMessage() + ").");
            ok = false; return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusFactions-Tradition"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    /** True when Factions accepted the progress (its reply is not an error line). */
    public boolean recordTraditionProgress(UUID factionId, String deedKey, double delta, boolean npcFaction) {
        if (!resolve() || factionId == null || deedKey == null || delta <= 0) return false;
        try {
            Object v = record.invoke(plugin, factionId, deedKey, delta, npcFaction);
            String s = v == null ? "" : String.valueOf(v);
            return !s.toLowerCase().contains("unknown") && !s.toLowerCase().contains("no tradition");
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }
}
