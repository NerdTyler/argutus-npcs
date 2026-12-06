package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusJustice (softdepend, house pattern):
 * exposed spies and bribe attempts become Justice offense records
 * under the TARGET faction's law (§25.11). Uses Justice's public API
 * surface on the plugin class — {@code recordOffense(String factionUuid,
 * String offenderKey, String offenderName, String offenseId)} →
 * JusticeManager.recordOffense(factionId, offenderKey, offenderName,
 * offenseId, 1, 0.5, 0, "API") — which returns the offense record id,
 * or "" when the article is disabled/absent in that faction's code
 * (there is no crime without a law). Absent Justice = available()
 * false; callers proceed with expulsion + their own ledger and say so.
 */
public final class JusticeHook implements RetryableHook {
    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object justicePlugin;
    private Method mRecordOffense;

    public JusticeHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled) never cached; genuine failure cached.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusJustice");
        if (plugin == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusJustice not present (yet) - exposed-spy Justice records are OFF (expulsion + NPCs ledger only)."); }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusJustice present but not enabled yet - justice hook will retry."); }
            return false;
        }
        resolved = true;
        try {
            justicePlugin = plugin;
            mRecordOffense = plugin.getClass().getMethod("recordOffense",
                    String.class, String.class, String.class, String.class);
            ok = true;
            logger.info("ArgutusJustice hooked - exposed spies route to Justice offense records.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusJustice hook failed (" + e.getMessage() + ") - Justice records OFF.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusJustice"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    /**
     * Write an offense record under the target faction's law code.
     * Returns the Justice offense id, or "" when Justice is absent OR
     * the faction's code carries no such article (no crime without a law).
     */
    public String recordOffense(UUID factionId, String offenderKey, String offenderName, String offenseId) {
        if (!resolve() || factionId == null) return "";
        try {
            Object r = mRecordOffense.invoke(justicePlugin, factionId.toString(), offenderKey, offenderName, offenseId);
            return r == null ? "" : String.valueOf(r);
        } catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }
}
