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
public final class ArtifactsHook {
    private final Logger logger;
    private boolean resolved, ok;
    private Object plugin;
    private Method mint;

    public ArtifactsHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        resolved = true;
        try {
            Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusArtifacts");
            if (p == null) { logger.info("ArgutusArtifacts not present - Great Work completions ledger their mint intent (§30.2.7)."); return false; }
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
