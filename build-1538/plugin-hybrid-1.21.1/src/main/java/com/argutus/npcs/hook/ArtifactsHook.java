package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusArtifacts (softdepend) — the Great Work
 * mint (SPEC §30.2 item 7 / Artifacts §A3.6, R7). Artifacts 1.0.0
 * exposes on its main class:
 *   public String mintGreatWorkArtifact(String factionUuid, String clazz,
 *       String name, String material, String makersLabel, String deliverToPlayerUuid)
 * returning the artifact id ("" when it cannot mint). Absence is a
 * ledger event on the caller side — a mint is NEVER faked here.
 */
public final class ArtifactsHook implements RetryableHook {
    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned;
    private Object plugin;
    private Method mint;

    public ArtifactsHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled) never cached; genuine seam failure cached.
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusArtifacts");
        if (p == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusArtifacts not present (yet) - Great Work completions ledger their mint intent (§30.2.7)."); }
            return false;
        }
        if (!p.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusArtifacts present but not enabled yet - artifacts hook will retry."); }
            return false;
        }
        resolved = true;
        try {
            mint = p.getClass().getMethod("mintGreatWorkArtifact", String.class, String.class, String.class,
                    String.class, String.class, String.class);
            plugin = p;
            ok = true;
            logger.info("ArgutusArtifacts hooked - Great Work mint live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusArtifacts mint seam failed (" + e.getMessage() + ") - mint intents will be ledgered.");
            ok = false; return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusArtifacts"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    /** Returns the artifact id, or "" when Artifacts is absent / refused. Never throws. */
    public String mintGreatWorkArtifact(String factionUuid, String clazz, String name, String material,
                                        String makersLabel, String deliverToPlayerUuid) {
        if (!resolve()) return "";
        try {
            Object v = mint.invoke(plugin, factionUuid, clazz, name, material, makersLabel, deliverToPlayerUuid);
            return v == null ? "" : String.valueOf(v);
        } catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }
}
