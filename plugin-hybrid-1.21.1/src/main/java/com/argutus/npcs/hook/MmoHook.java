package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * §M (NPCs 1.5.36, patch N-1) — reflective hook into ArgutusMmo
 * (softdepend), house RetryableHook pattern like CompaniesHook.
 * Resolves the plugin class and the four public quest seams the
 * module publishes for poster plugins:
 *   questPostingAllowed(UUID, String, double)
 *   registerQuest(String, UUID, UUID, String, UUID, Map)
 *   questFamilyKnown(String)
 *   encounterSourceExists(String)
 * Each method resolves in its OWN try/catch (the CompaniesHook
 * stamp pattern): a module build missing one seam degrades that
 * seam to false, never the whole hook. FAIL-SOFT throughout: an
 * absent module makes every call false — no quest posts, and the
 * rest of ArgutusNpcs is unaffected. Resolution is LAZY (first use
 * / retry driver), so install order never matters and no test or
 * boot path requires the module present.
 */
public final class MmoHook implements RetryableHook {

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private boolean absentWarned;
    private boolean notReadyWarned;
    private Object mmoPlugin;
    private Method mPostingAllowed, mRegisterQuest, mFamilyKnown, mEncounterExists;
    private boolean seamsResolved;

    public MmoHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        Plugin plugin;
        try { plugin = Bukkit.getPluginManager().getPlugin("ArgutusMmo"); }
        catch (RuntimeException e) { return false; } // no server (tests) — transient, never cached
        if (plugin == null) {
            if (!absentWarned) {
                absentWarned = true;
                logger.info("ArgutusMmo not present (yet) - quest posting is OFF (fail-soft).");
            }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) {
                notReadyWarned = true;
                logger.info("ArgutusMmo present but not enabled yet - mmo hook will retry.");
            }
            return false;
        }
        mmoPlugin = plugin;
        resolved = true;
        ok = true;
        logger.info("ArgutusMmo hooked - quest posting seams live (each seam still resolves fail-soft).");
        return true;
    }

    private void resolveSeams() {
        if (seamsResolved || !resolve()) return;
        seamsResolved = true;
        Class<?> c = mmoPlugin.getClass();
        try { mPostingAllowed = c.getMethod("questPostingAllowed", UUID.class, String.class, double.class); }
        catch (ReflectiveOperationException e) { mPostingAllowed = null; }
        try { mRegisterQuest = c.getMethod("registerQuest", String.class, UUID.class, UUID.class, String.class, UUID.class, Map.class); }
        catch (ReflectiveOperationException e) { mRegisterQuest = null; }
        try { mFamilyKnown = c.getMethod("questFamilyKnown", String.class); }
        catch (ReflectiveOperationException e) { mFamilyKnown = null; }
        try { mEncounterExists = c.getMethod("encounterSourceExists", String.class); }
        catch (ReflectiveOperationException e) { mEncounterExists = null; }
        if (mPostingAllowed == null || mRegisterQuest == null)
            logger.info("ArgutusMmo predates the quest poster seams (questPostingAllowed/registerQuest unresolved) — quest posting stays OFF.");
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusMmo"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    private Boolean callBool(Method m, Object... args) {
        resolveSeams();
        if (m == null) return null;
        try {
            Object r = m.invoke(mmoPlugin, args);
            return r instanceof Boolean b ? b : null;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    /** IA-5: the module's per-quest cap (1000) + per-giver daily quest budget, judged BEFORE escrow moves. Absent module/seam → false. */
    public boolean questPostingAllowed(UUID giverId, String giverKind, double reward) {
        Boolean r = callBool(mPostingAllowed, giverId, giverKind, reward);
        return Boolean.TRUE.equals(r);
    }

    /** Register a posted contract as a quest objective with the module. False → the caller cancels + refunds. */
    public boolean registerQuest(String family, UUID contractId, UUID giverId, String giverKind, UUID posterPerson, Map<String, String> spec) {
        Boolean r = callBool(mRegisterQuest, family, contractId, giverId, giverKind, posterPerson, spec);
        return Boolean.TRUE.equals(r);
    }

    public boolean questFamilyKnown(String family) {
        Boolean r = callBool(mFamilyKnown, family);
        return Boolean.TRUE.equals(r);
    }

    /** C5's honest dormancy check: no designated encounter source → no boss bounty posts. */
    public boolean encounterSourceExists(String bossId) {
        if (bossId == null || bossId.isBlank()) return false;
        Boolean r = callBool(mEncounterExists, bossId);
        return Boolean.TRUE.equals(r);
    }
}
