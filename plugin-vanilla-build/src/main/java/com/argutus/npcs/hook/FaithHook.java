package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFaith (softdepend), house pattern.
 * Faith owns the authoritative religion registry + citizen-faith
 * store; NPCs keeps a cached faith string on each record and prefers
 * this hook whenever Faith is present. If Faith is absent, every
 * lookup degrades to the record's own field / empty — citizen faith
 * effects simply have no state faith to compare against.
 */
public final class FaithHook {
    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private Object faithPlugin;
    private Method mMarriageDoctrinePlural, mStateFaithOf, mFaithOfNpc, mMajorityFaithOf, mSynergyFlags,
            mCensurePressure, mRecordPersecution, mPendingReleases, mSwitchShockUntil;

    public FaithHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        resolved = true;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusFaith");
            if (plugin == null) {
                logger.info("ArgutusFaith not present - citizen faith runs on record fields only (no state faiths).");
                return false;
            }
            faithPlugin = plugin;
            Class<?> c = plugin.getClass();
            mStateFaithOf = c.getMethod("stateFaithOf", UUID.class);
            mFaithOfNpc = c.getMethod("faithOfNpc", UUID.class);
            mMajorityFaithOf = c.getMethod("majorityFaithOf", UUID.class);
            try { mSynergyFlags = c.getMethod("synergyFlags", UUID.class); } catch (NoSuchMethodException ignored) {}
            try { mCensurePressure = c.getMethod("censurePressure", UUID.class); } catch (NoSuchMethodException ignored) {}
            try { mRecordPersecution = c.getMethod("recordPersecution", String.class, UUID.class, double.class); } catch (NoSuchMethodException ignored) {}
            try { mPendingReleases = c.getMethod("pendingPrisonerReleases"); } catch (NoSuchMethodException ignored) {}
            try { mSwitchShockUntil = c.getMethod("switchShockUntil", UUID.class); } catch (NoSuchMethodException ignored) {}
            try { mMarriageDoctrinePlural = c.getMethod("marriageDoctrinePlural", String.class); } catch (NoSuchMethodException ignored) {}
            ok = true;
            logger.info("ArgutusFaith hook live: state faiths, citizen faith and persecution ledger connected.");
            return true;
        } catch (Exception e) {
            logger.warning("ArgutusFaith present but its API could not be resolved (" + e.getMessage() + ") - faith effects degraded.");
            return false;
        }
    }

    public boolean available() { return resolve(); }

    private Object call(Method m, Object... args) {
        if (!resolve() || m == null) return null;
        try { return m.invoke(faithPlugin, args); } catch (Exception e) { return null; }
    }

    /** Marriage doctrine of a religion: true = plural permitted (Tyler 2026-11-27). Absent Faith/older builds = monogamous. */
    public boolean marriageDoctrinePlural(String religionId) {
        Object r = call(mMarriageDoctrinePlural, religionId);
        return Boolean.TRUE.equals(r);
    }

    public String stateFaithOf(UUID factionId) {
        Object r = call(mStateFaithOf, factionId);
        return r == null ? "" : String.valueOf(r);
    }

    public String faithOfNpc(UUID npcId, String fallback) {
        Object r = call(mFaithOfNpc, npcId);
        return r == null || String.valueOf(r).isBlank() ? (fallback == null ? "" : fallback) : String.valueOf(r);
    }

    public String majorityFaithOf(UUID factionId) {
        Object r = call(mMajorityFaithOf, factionId);
        return r == null ? "" : String.valueOf(r);
    }

    @SuppressWarnings("unchecked")
    public List<String> synergyFlags(UUID factionId) {
        Object r = call(mSynergyFlags, factionId);
        return r instanceof List ? (List<String>) r : List.of();
    }

    public double censurePressure(UUID factionId) {
        Object r = call(mCensurePressure, factionId);
        return r instanceof Number ? ((Number) r).doubleValue() : 0;
    }

    public void recordPersecution(String religionId, UUID byFaction, double points) {
        if (religionId == null || religionId.isBlank() || byFaction == null || points <= 0) return;
        call(mRecordPersecution, religionId, byFaction, points);
    }

    @SuppressWarnings("unchecked")
    public List<String> pendingPrisonerReleases() {
        Object r = call(mPendingReleases);
        return r instanceof List ? (List<String>) r : List.of();
    }

    public long switchShockUntil(UUID factionId) {
        Object r = call(mSwitchShockUntil, factionId);
        return r instanceof Number ? ((Number) r).longValue() : 0;
    }
}
