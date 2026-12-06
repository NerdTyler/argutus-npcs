package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFactions' PUBLIC military API
 * (ArgutusFactions#militaryHook -> MilitaryHook, Factions 1.5.0):
 * the shared rank ladder, promotion math + citizen auto-promotion
 * ceiling, daily pay, standing counts, war-party/order records and
 * after-action filing. Factions owns the ladder MATH and the party
 * RECORDS; NPCs owns citizen soldiers and their physical postings.
 * Absent Factions/military = available() false; band rank records
 * then stay band-local (flagged in the band record's ranks map) and
 * every consumer degrades to the local ladder in MercenaryMath.
 */
public final class MilitaryHook implements RetryableHook {
    private final Logger logger;
    private boolean resolved, ok;
    private boolean absentWarned, notReadyWarned, nullHookWarned;
    private Object hook;
    private Method mLadder, mRankName, mPromoScore, mCitizenAuto, mDailyPay, mActiveSoldiers,
            mExpectedDefenders, mActiveParties, mFileAar, mPlayerRank;

    public MilitaryHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        // §34 (1.4.2): unified semantics — transient outcomes (absent /
        // not yet enabled) never cached. §39 (1.5.4, MED-2): a null
        // militaryHook() return from the enable race is transient too;
        // only genuine signature failures against enabled Factions cache.
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
        if (plugin == null) {
            if (!absentWarned) { absentWarned = true; logger.info("ArgutusFactions not present (yet) - military ladder reads are band-local."); }
            return false;
        }
        if (!plugin.isEnabled()) {
            if (!notReadyWarned) { notReadyWarned = true; logger.info("ArgutusFactions present but not enabled yet - military hook will retry."); }
            return false;
        }
        Object hookObj;
        try {
            hookObj = plugin.getClass().getMethod("militaryHook").invoke(plugin);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The seam method itself is missing/broken against an ENABLED
            // Factions: a genuine signature failure — cached (§34).
            resolved = true;
            logger.warning("MilitaryHook failed (" + e.getMessage() + ") - band ranks stay band-local.");
            ok = false;
            return false;
        }
        if (hookObj == null) {
            // §39 (1.5.4, audit MED-2): Factions is ENABLED but its
            // military hook object is not built yet — the enable race.
            // TRANSIENT: never cached; the next call (or the retry
            // driver) retries. Pre-1.5.4 this was cached like a
            // signature failure and the shared ladder died silently.
            if (!nullHookWarned) {
                nullHookWarned = true;
                logger.info("ArgutusFactions enabled but militaryHook() returned null (not built yet) - military hook will retry.");
            }
            return false;
        }
        hook = hookObj;
        resolved = true;
        try {
            Class<?> h = hook.getClass();
            mLadder = h.getMethod("rankLadder");
            mRankName = h.getMethod("rankName", String.class, String.class);
            mPromoScore = h.getMethod("promotionScore", int.class, int.class, int.class, int.class, int.class, int.class, int.class, String.class);
            mCitizenAuto = h.getMethod("citizenAutoPromotionAllowed", String.class);
            mDailyPay = h.getMethod("dailyPay", String.class, String.class, double.class, boolean.class);
            mActiveSoldiers = h.getMethod("activeSoldiers", UUID.class);
            mExpectedDefenders = h.getMethod("expectedDefenders", UUID.class, String.class);
            mActiveParties = h.getMethod("activeParties", UUID.class);
            mFileAar = h.getMethod("fileAfterActionReport", UUID.class, UUID.class, int.class, int.class, String.class);
            mPlayerRank = h.getMethod("playerRank", UUID.class, UUID.class);
            ok = true;
            logger.info("Factions MilitaryHook hooked - shared ladder, party records and AAR filing live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("MilitaryHook failed (" + e.getMessage() + ") - band ranks stay band-local.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    @Override public String hookName() { return "ArgutusFactions-Military"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

    @SuppressWarnings("unchecked")
    public List<String> rankLadder() {
        if (!resolve()) return List.of();
        try { Object r = mLadder.invoke(hook); return r instanceof List<?> l ? (List<String>) l : List.of(); }
        catch (ReflectiveOperationException | RuntimeException e) { return List.of(); }
    }

    public String rankName(String governmentId, String rank) {
        if (!resolve()) return rank == null ? "" : rank;
        try { Object r = mRankName.invoke(hook, governmentId == null ? "" : governmentId, rank); return r == null ? rank : String.valueOf(r); }
        catch (ReflectiveOperationException | RuntimeException e) { return rank; }
    }

    public double promotionScore(int serviceDays, int musters, int battles, int defense, int training, int commendations, int skillTotal, String governmentId) {
        if (!resolve()) return 0;
        try { Object r = mPromoScore.invoke(hook, serviceDays, musters, battles, defense, training, commendations, skillTotal, governmentId); return r instanceof Number n ? n.doubleValue() : 0; }
        catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    /** Citizen auto-promotion ceiling (Sergeant on the Factions ladder) — citizens never auto-promote past it. */
    public boolean citizenAutoPromotionAllowed(String toRank) {
        if (!resolve()) return false;
        try { Object r = mCitizenAuto.invoke(hook, toRank); return Boolean.TRUE.equals(r); }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    public int activeSoldiers(UUID factionId) {
        if (!resolve() || factionId == null) return 0;
        try { Object r = mActiveSoldiers.invoke(hook, factionId); return r instanceof Number n ? n.intValue() : 0; }
        catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    /** Factions' own expected-defenders count (player postings) for a claim — NPCs ADDS its citizen postings on top. */
    public int expectedDefenders(UUID factionId, String claimKey) {
        if (!resolve() || factionId == null) return 0;
        try { Object r = mExpectedDefenders.invoke(hook, factionId, claimKey); return r instanceof Number n ? n.intValue() : 0; }
        catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> activeParties(UUID factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (!resolve() || factionId == null) return out;
        try {
            Object r = mActiveParties.invoke(hook, factionId);
            if (r instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> m) {
                Map<String, Object> copy = new java.util.LinkedHashMap<>();
                m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                out.add(copy);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return out;
    }

    /** File an after-action report against a Factions war-party record (record only — Factions spawns no entities). */
    public boolean fileAfterActionReport(UUID factionId, UUID partyId, int returned, int casualties, String result) {
        if (!resolve() || factionId == null || partyId == null) return false;
        try { mFileAar.invoke(hook, factionId, partyId, returned, casualties, result); return true; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    public String playerRank(UUID factionId, UUID player) {
        if (!resolve()) return "";
        try { Object r = mPlayerRank.invoke(hook, factionId, player); return r == null ? "" : String.valueOf(r); }
        catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }
}
