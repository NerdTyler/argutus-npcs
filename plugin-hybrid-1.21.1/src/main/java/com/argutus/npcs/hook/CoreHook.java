package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusCore (softdepend) — §35 (1.4.3). Its
 * one job: read the jobs module's PLACED-BLOCK REGISTRY (the
 * anti-farm tracker) so Director site prep (TerraformMath layer a)
 * never touches a block a player placed.
 *
 * Resolved API (verified against ArgutusCore 1.7.x source):
 *   ArgutusCore#modules() -> List<CoreModule>
 *   com.argutus.core.jobs.JobsModule#tracker() -> PlacedTracker
 *   PlacedTracker#contains(String key), key = "world;x;y;z"
 *
 * The live tracker is the primary source (it is the in-memory set
 * Core itself consults). Core's per-server placed-blocks.yml — the
 * tracker's own persistence file, in Core's data folder — is the
 * fallback when the reflective route fails against an enabled Core
 * (and a union top-up while connected: the file only ever ADDS
 * protection, and any staleness in it errs toward protecting, never
 * toward clearing). The file snapshot refreshes when its mtime
 * moves.
 *
 * Resolution follows the house hook semantics (§34): a TRANSIENT
 * outcome (Core absent, or present but not yet enabled, or its jobs
 * module not yet registered) is NEVER cached — the retry driver
 * keeps calling; a GENUINE failure (signature problem against an
 * enabled Core with no readable data file) IS cached.
 */
public final class CoreHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private boolean absentWarned;
    private boolean notReadyWarned;
    private Object tracker;
    private Method containsMethod;
    private File dataFile;
    private long dataFileMtime = -1;
    private final Set<String> filePlaced = new HashSet<>();
    private boolean fileRouteLogged;

    public CoreHook(Logger logger) { this.logger = logger; }

    /** The registry key format — identical to Core's PlacedTracker.key. */
    public static String placedKey(String world, int x, int y, int z) {
        return world + ";" + x + ";" + y + ";" + z;
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusCore"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private boolean resolve() {
        if (resolved) return ok;
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusCore");
        if (plugin == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.warning("ArgutusCore not present (yet) - placed-block registry unavailable; "
                        + "Director site prep (§35) falls back to the seed-diff layer alone.");
            }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusCore present but not enabled yet - Core hook will retry.");
            }
            return false;
        }
        // The data file route is set up first: it is the fallback if
        // the reflective route fails, and a union top-up if it works.
        if (plugin instanceof JavaPlugin jp) {
            File f = new File(jp.getDataFolder(), "placed-blocks.yml");
            if (f.isFile()) dataFile = f;
        }
        try {
            Method modulesMethod = plugin.getClass().getMethod("modules");
            Object modulesObj = modulesMethod.invoke(plugin);
            if (modulesObj instanceof List<?> modules) {
                for (Object module : modules) {
                    if (module != null && module.getClass().getName().equals("com.argutus.core.jobs.JobsModule")) {
                        Object t = module.getClass().getMethod("tracker").invoke(module);
                        if (t != null) {
                            containsMethod = t.getClass().getMethod("contains", String.class);
                            tracker = t;
                        }
                        break;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusCore placed-block registry: reflective route failed ("
                    + e.getClass().getSimpleName() + ": " + e.getMessage() + ") - trying the data file.");
            tracker = null;
            containsMethod = null;
        }
        if (tracker != null) {
            resolved = true;
            ok = true;
            logger.info("ArgutusCore hooked - placed-block registry live (jobs anti-farm tracker).");
            return true;
        }
        // Jobs module absent from the module list: Core may still be
        // mid-enable (modules register during its onEnable) — that is
        // transient UNLESS the data file proves Core finished enabling
        // without a tracker (jobs module disabled in Core's config).
        if (dataFile != null && refreshFile()) {
            resolved = true;
            ok = true;
            if (!fileRouteLogged) {
                fileRouteLogged = true;
                logger.info("ArgutusCore placed-block registry live via placed-blocks.yml "
                        + "(reflective tracker route unavailable; file snapshot, refreshes on change).");
            }
            return true;
        }
        if (!notReadyWarned) {
            notReadyWarned = true;
            logger.info("ArgutusCore enabled but its jobs tracker is not available yet - Core hook will retry.");
        }
        return false;
    }

    /** Reload the data-file snapshot when it changed. Returns true when a snapshot is held. */
    private boolean refreshFile() {
        if (dataFile == null) return false;
        long mtime = dataFile.lastModified();
        if (mtime != dataFileMtime) {
            try {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(dataFile);
                filePlaced.clear();
                filePlaced.addAll(yaml.getStringList("placed"));
                dataFileMtime = mtime;
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    /**
     * Layer (a) query: was this block placed by a player, per Core's
     * tracker? Only meaningful when available() — callers treat an
     * unavailable registry as "layer inactive", never as "not placed".
     */
    public boolean isPlayerPlaced(String world, int x, int y, int z) {
        if (!available()) return false;
        String key = placedKey(world, x, y, z);
        if (tracker != null && containsMethod != null) {
            try {
                if (Boolean.TRUE.equals(containsMethod.invoke(tracker, key))) return true;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // fall through to the file snapshot
            }
        }
        if (dataFile != null && refreshFile()) return filePlaced.contains(key);
        return false;
    }
}
