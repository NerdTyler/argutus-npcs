package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCrown (softdepend, house pattern):
 * legitimacy / exhaustion / prestige reads on the plugin's public
 * API (ArgutusCrown#legitimacyOf / #exhaustionOf / #prestigeOf,
 * Crown 1.1.0) plus the active-pretender check via CrownManager's
 * data (CrownData.activePretenderOf). Crown pressure feeds coup /
 * civil-war triggers and civil-war exhaustion (§25.9, §7 crisis
 * interplay). Absent Crown = available() false and callers proceed
 * without those inputs — never faked.
 */
public final class CrownHook implements RetryableHook {
    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object crownPlugin;
    private Method mLegitimacy, mExhaustion, mPrestige;
    private Object crownData;
    private Method mActivePretender;

    public CrownHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled) never cached; genuine failure cached.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCrown");
        if (plugin == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusCrown not present (yet) - legitimacy/pretender pressure inputs are OFF (politics runs without them)."); }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusCrown present but not enabled yet - crown hook will retry."); }
            return false;
        }
        resolved = true;
        try {
            crownPlugin = plugin;
            mLegitimacy = plugin.getClass().getMethod("legitimacyOf", UUID.class);
            mExhaustion = plugin.getClass().getMethod("exhaustionOf", UUID.class);
            mPrestige = plugin.getClass().getMethod("prestigeOf", UUID.class);
            try {
                Object manager = plugin.getClass().getMethod("manager").invoke(plugin);
                if (manager != null) {
                    crownData = manager.getClass().getMethod("data").invoke(manager);
                    if (crownData != null) mActivePretender = crownData.getClass().getMethod("activePretenderOf", UUID.class);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) { crownData = null; mActivePretender = null; }
            ok = true;
            logger.info("ArgutusCrown hooked - legitimacy/exhaustion/pretender pressure live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCrown hook failed (" + e.getMessage() + ") - Crown pressure inputs OFF.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusCrown"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private double num(Method m, UUID factionId, double fallback) {
        if (!resolve()) return fallback;
        try {
            Object r = m.invoke(crownPlugin, factionId);
            return r instanceof Number n ? n.doubleValue() : fallback;
        } catch (ReflectiveOperationException | RuntimeException e) { return fallback; }
    }

    /** Crown legitimacy 0..100 (50 neutral fallback when Crown is absent — callers gate on available()). */
    public double legitimacy(UUID factionId) { return num(mLegitimacy, factionId, 50); }

    /** Crown war exhaustion 0..100 — feeds civil-war peace chance. */
    public double exhaustion(UUID factionId) { return num(mExhaustion, factionId, 0); }

    public double prestige(UUID factionId) { return num(mPrestige, factionId, 0); }

    /** True when an ACTIVE pretender presses a claim against this faction (coup/civil-war pressure input). */
    public boolean hasActivePretender(UUID factionId) {
        if (!resolve() || crownData == null || mActivePretender == null) return false;
        try { return mActivePretender.invoke(crownData, factionId) != null; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }
}
