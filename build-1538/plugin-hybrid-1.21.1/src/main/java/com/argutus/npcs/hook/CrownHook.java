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
            ok = true;
            // §39 (1.5.4, LOW-1): the pretender sub-seam resolves
            // separately — a null manager()/data() here is TRANSIENT
            // and must not leave the hook "CONNECTED" with
            // hasActivePretender() false forever.
            resolvePretender();
            logger.info("ArgutusCrown hooked - legitimacy/exhaustion/pretender pressure live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCrown hook failed (" + e.getMessage() + ") - Crown pressure inputs OFF.");
            ok = false;
            return false;
        }
    }

    // §39 (1.5.4, LOW-1): pretender sub-seam state.
    private boolean pretenderHardFailed;
    private boolean pretenderTransientWarned;

    private boolean resolvePretender() {
        if (mActivePretender != null) return true;
        if (pretenderHardFailed) return false;
        if (crownPlugin == null) return false;
        try {
            Object manager = crownPlugin.getClass().getMethod("manager").invoke(crownPlugin);
            if (manager == null) {
                if (!pretenderTransientWarned) {
                    pretenderTransientWarned = true;
                    logger.info("ArgutusCrown manager() returned null (enable race) - pretender seam will retry.");
                }
                return false;
            }
            Object data = manager.getClass().getMethod("data").invoke(manager);
            if (data == null) {
                if (!pretenderTransientWarned) {
                    pretenderTransientWarned = true;
                    logger.info("ArgutusCrown manager data() returned null (enable race) - pretender seam will retry.");
                }
                return false;
            }
            mActivePretender = data.getClass().getMethod("activePretenderOf", UUID.class);
            crownData = data;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            pretenderHardFailed = true;
            logger.warning("ArgutusCrown pretender seam failed (" + e.getMessage()
                    + ") - pretender pressure input OFF (cached genuine failure).");
            return false;
        }
    }

    /** §39 (LOW-1): cached-state reads + driver entry point for the CrownSubSeams slot. */
    public boolean pretenderConnected() { return mActivePretender != null; }
    public boolean pretenderHardFailed() { return pretenderHardFailed; }
    public boolean retryPretender() { return resolve() && resolvePretender(); }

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
        if (!resolve() || !resolvePretender()) return false;
        try { return mActivePretender.invoke(crownData, factionId) != null; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }
}
