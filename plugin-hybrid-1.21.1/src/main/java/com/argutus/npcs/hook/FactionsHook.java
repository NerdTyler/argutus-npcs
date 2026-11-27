package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reflective hook into ArgutusFactions (softdepend) — the same house
 * pattern ArgutusCompanies uses. ArgutusNpcs is an ADDON for
 * ArgutusFactions: claims, governments, doctrines and treasuries come
 * from Factions when present. If Factions is absent, available() is
 * false and every faction-dependent system stays off; the plugin
 * itself still loads and logs why.
 *
 * Resolved API (verified against ArgutusFactions 1.2.x source):
 *   ArgutusFactions#manager() -> FactionManager
 *   FactionManager: factionOf(UUID), byId(UUID), claimOwnerAt(Location)
 *   Faction: id(), name(), governmentId(), doctrineId(), leader(),
 *            members(), claims(), treasury(), hasHome(),
 *            homeWorld(), homeX(), homeY(), homeZ()
 *   TreasuryLedger: balance(), deposit(double), withdraw(double)
 */
public final class FactionsHook {

    public record FactionInfo(UUID id, String name, String governmentId, String doctrineId,
                              UUID leader, double treasuryBalance, int claimCount,
                              boolean hasHome, String homeWorld, double homeX, double homeY, double homeZ,
                              String compositionStatus, String compositionRace, boolean cursed) {
        public boolean ethnostate() { return "ETHNOSTATE".equalsIgnoreCase(compositionStatus); }
    }

    private final Logger logger;
    private boolean resolved;
    private boolean ok;
    private Object manager;
    private Method factionOfMethod, byIdMethod, claimOwnerAtMethod, warsMethod, allFactionsMethod;
    private Method fId, fName, fGov, fDoctrine, fLeader, fClaims, fTreasury, fHasHome, fHomeWorld, fHomeX, fHomeY, fHomeZ;
    private Method fCompositionStatus, fCompositionRace, fCursedActive;
    private Method tBalance, tDeposit, tWithdraw;

    public FactionsHook(Logger logger) { this.logger = logger; }

    private boolean resolve() {
        if (resolved) return ok;
        resolved = true;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
            if (plugin == null) {
                logger.warning("ArgutusFactions not present - ArgutusNpcs faction-dependent systems are OFF "
                        + "(citizens/workers tied to claims and governments disabled). Install ArgutusFactions to enable them.");
                return false;
            }
            manager = plugin.getClass().getMethod("manager").invoke(plugin);
            Class<?> mgr = manager.getClass();
            factionOfMethod = mgr.getMethod("factionOf", UUID.class);
            byIdMethod = mgr.getMethod("byId", UUID.class);
            claimOwnerAtMethod = mgr.getMethod("claimOwnerAt", Location.class);
            try { warsMethod = mgr.getMethod("wars"); } catch (NoSuchMethodException ignored) { warsMethod = null; }
            try { allFactionsMethod = mgr.getMethod("factions"); } catch (NoSuchMethodException ignored) { allFactionsMethod = null; }
            Class<?> factionClass = Class.forName("com.argutus.factions.model.Faction");
            fId = factionClass.getMethod("id");
            fName = factionClass.getMethod("name");
            fGov = factionClass.getMethod("governmentId");
            fDoctrine = factionClass.getMethod("doctrineId");
            fLeader = factionClass.getMethod("leader");
            fClaims = factionClass.getMethod("claims");
            fTreasury = factionClass.getMethod("treasury");
            fHasHome = factionClass.getMethod("hasHome");
            fHomeWorld = factionClass.getMethod("homeWorld");
            fHomeX = factionClass.getMethod("homeX");
            fHomeY = factionClass.getMethod("homeY");
            fHomeZ = factionClass.getMethod("homeZ");
            try { fCompositionStatus = factionClass.getMethod("compositionStatus"); } catch (NoSuchMethodException ignored) {}
            try { fCompositionRace = factionClass.getMethod("compositionRace"); } catch (NoSuchMethodException ignored) {}
            try { fCursedActive = factionClass.getMethod("cursedActive"); } catch (NoSuchMethodException ignored) {}
            ok = true;
            logger.info("ArgutusFactions hooked - claims/government/treasury layer live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusFactions hook failed (" + e.getMessage() + ") - faction-dependent systems OFF.");
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    private boolean resolveTreasury(Object faction) {
        if (tBalance != null) return true;
        try {
            Object treasury = fTreasury.invoke(faction);
            if (treasury == null) return false;
            Class<?> ledger = treasury.getClass();
            tBalance = ledger.getMethod("balance");
            tDeposit = ledger.getMethod("deposit", double.class);
            tWithdraw = ledger.getMethod("withdraw", double.class);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    private FactionInfo info(Object faction, UUID caller) {
        if (faction == null) return null;
        try {
            double bal = 0;
            if (resolveTreasury(faction)) {
                Object t = fTreasury.invoke(faction);
                bal = ((Number) tBalance.invoke(t)).doubleValue();
            }
            Set<?> claims = (Set<?>) fClaims.invoke(faction);
            boolean hasHome = (Boolean) fHasHome.invoke(faction);
            return new FactionInfo(
                    (UUID) fId.invoke(faction),
                    (String) fName.invoke(faction),
                    (String) fGov.invoke(faction),
                    (String) fDoctrine.invoke(faction),
                    (UUID) fLeader.invoke(faction),
                    bal,
                    claims == null ? 0 : claims.size(),
                    hasHome,
                    hasHome ? (String) fHomeWorld.invoke(faction) : "",
                    hasHome ? ((Number) fHomeX.invoke(faction)).doubleValue() : 0,
                    hasHome ? ((Number) fHomeY.invoke(faction)).doubleValue() : 0,
                    hasHome ? ((Number) fHomeZ.invoke(faction)).doubleValue() : 0,
                    fCompositionStatus != null ? (String) fCompositionStatus.invoke(faction) : "",
                    fCompositionRace != null ? (String) fCompositionRace.invoke(faction) : null,
                    fCursedActive != null && (Boolean) fCursedActive.invoke(faction));
        } catch (ReflectiveOperationException e) { return null; }
    }

    public FactionInfo factionOf(UUID player) {
        if (!resolve()) return null;
        try { return info(factionOfMethod.invoke(manager, player), player); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public FactionInfo byId(UUID factionId) {
        if (!resolve() || factionId == null) return null;
        try { return info(byIdMethod.invoke(manager, factionId), null); }
        catch (ReflectiveOperationException e) { return null; }
    }

    /** All factions on the server (empty when the hook or method is unavailable). */
    public List<FactionInfo> allFactions() {
        if (!available() || allFactionsMethod == null) return List.of();
        try {
            Object all = allFactionsMethod.invoke(manager);
            List<FactionInfo> out = new ArrayList<>();
            if (all instanceof Map<?, ?> map) for (Object f : map.values()) { var i = info(f, null); if (i != null) out.add(i); }
            else if (all instanceof Collection<?> col) for (Object f : col) { var i = info(f, null); if (i != null) out.add(i); }
            return out;
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }

    /** True if the two factions have a DECLARED WAR between them (Factions wars map, pair-keyed). */
    public boolean atWarBetween(UUID a, UUID b) {
        if (!available() || warsMethod == null || a == null || b == null) return false;
        try {
            Object wars = warsMethod.invoke(manager);
            if (!(wars instanceof Map<?, ?> map)) return false;
            String x = a.toString(), y = b.toString();
            String key = x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
            return map.containsKey(key);
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    /** Faction owning the claim at a location, or null for wilderness. */
    public FactionInfo claimOwnerAt(Location loc) {
        if (!resolve() || loc == null) return null;
        try { return info(claimOwnerAtMethod.invoke(manager, loc), null); }
        catch (ReflectiveOperationException e) { return null; }
    }

    public boolean treasuryDeposit(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            Object t = fTreasury.invoke(faction);
            tDeposit.invoke(t, amount);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public boolean treasuryWithdraw(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            Object t = fTreasury.invoke(faction);
            double bal = ((Number) tBalance.invoke(t)).doubleValue();
            if (bal < amount) return false;
            Object result = tWithdraw.invoke(t, amount);
            return !(result instanceof Boolean b) || b;
        } catch (ReflectiveOperationException e) { return false; }
    }
}
