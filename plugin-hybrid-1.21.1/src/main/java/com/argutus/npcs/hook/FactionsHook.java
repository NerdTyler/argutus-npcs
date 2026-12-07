package com.argutus.npcs.hook;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
public final class FactionsHook implements RetryableHook {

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
    private Method createSystemMethod, claimLimitMethod, mgrSaveMethod, fSetHome, fClaimTimes;
    private Method activeClaimVetoMethod, pluginGetConfigMethod;
    // 1.5.36 seam (b): Factions §U1 §10 Director claim-first — OPTIONAL methods on the
    // Factions PLUGIN (not the manager). Absent (pre-1.6.12 Factions) => the judge
    // refuses every gated act: refuse-don't-guess.
    private Method unitaryFreshMethod, unitaryClaimMethod;
    // §82 (1.5.46): the treasury unitary seam — plugin.unitary() ->
    // UnitaryService.freshApply / writeThrough, resolved separately and
    // OPTIONAL: absent (pre-1.6.12 Factions) the treasury keeps the pure
    // local path, which is Factions' own migration posture (no shared
    // record -> the local copy is all there is).
    private Method unitaryServiceMethod, unitaryFreshApplyMethod, unitaryWriteThroughMethod;
    private java.lang.reflect.Field sharedTreasuryField;
    private boolean unitaryTreasuryResolved;
    private Plugin factionsPlugin;
    private java.lang.reflect.Field claimOwnerField;
    private Method fId, fName, fGov, fDoctrine, fLeader, fClaims, fTreasury, fHasHome, fHomeWorld, fHomeX, fHomeY, fHomeZ;
    private Method fCompositionStatus, fCompositionRace, fCursedActive;
    private Method tBalance, tDeposit, tWithdraw;

    public FactionsHook(Logger logger) { this.logger = logger; }

    /**
     * 1.5.36 seam (b): the Director claim-first judge (Factions SPEC §U1 §10).
     * judgeFresh loads the faction's shared record fresh on the Factions side;
     * claimGlobalAct claims the act in that record first. Either seam method
     * missing (Factions older than 1.6.12, unitary disabled, record unreadable)
     * makes the judge refuse — the Director does not claim on a guess.
     */
    public com.argutus.npcs.logic.DirectorClaimGate.SharedFactionJudge directorJudge() {
        return new com.argutus.npcs.logic.DirectorClaimGate.SharedFactionJudge() {
            @Override public boolean judgeFresh(UUID factionId) {
                if (!resolve() || factionsPlugin == null || unitaryFreshMethod == null) return false;
                try {
                    return unitaryFreshMethod.invoke(factionsPlugin, factionId) != null;
                } catch (ReflectiveOperationException e) {
                    return false;
                }
            }
            @Override public boolean claimGlobalAct(UUID factionId, String actKey, String dayStamp) {
                if (!resolve() || factionsPlugin == null || unitaryClaimMethod == null) return false;
                try {
                    return Boolean.TRUE.equals(unitaryClaimMethod.invoke(factionsPlugin, factionId, actKey, dayStamp));
                } catch (ReflectiveOperationException e) {
                    return false;
                }
            }
        };
    }

    private boolean absentWarned;
    private boolean notReadyWarned;

    private boolean resolve() {
        if (resolved) return ok;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
            if (plugin == null) {
                // Transient (plugin load order) until proven absent: do NOT cache
                // this outcome - a later call must retry. Log once only.
                if (!absentWarned) {
                    absentWarned = true;
                    logger.warning("ArgutusFactions not present (yet) - ArgutusNpcs faction-dependent systems are OFF "
                            + "(citizens/workers tied to claims and governments disabled). Install ArgutusFactions to enable them.");
                }
                return false;
            }
            // Load-order race (circular softdepend): Factions may be loaded but
            // not yet enabled, so its manager is still null. That is TRANSIENT,
            // not a hook failure - return false WITHOUT setting resolved, so the
            // next call retries once Factions has enabled. (1.3.3 fix: 1.3.2 and
            // earlier cached this NPE permanently and the hook never recovered.)
            Object mgrObj = plugin.isEnabled() ? plugin.getClass().getMethod("manager").invoke(plugin) : null;
            if (mgrObj == null) {
                if (!notReadyWarned) {
                    notReadyWarned = true;
                    logger.info("ArgutusFactions present but not enabled yet - faction hook will retry.");
                }
                return false;
            }
            manager = mgrObj;
            factionsPlugin = plugin;
            Class<?> mgr = manager.getClass();
            factionOfMethod = mgr.getMethod("factionOf", UUID.class);
            byIdMethod = mgr.getMethod("byId", UUID.class);
            claimOwnerAtMethod = mgr.getMethod("claimOwnerAt", Location.class);
            try { warsMethod = mgr.getMethod("wars"); } catch (NoSuchMethodException ignored) { warsMethod = null; }
            try { allFactionsMethod = mgr.getMethod("factions"); } catch (NoSuchMethodException ignored) { allFactionsMethod = null; }
            // Phase 9: system-faction founding + programmatic claims (FactionManager, verified against 1.2.x source).
            try { createSystemMethod = mgr.getMethod("createSystemFaction", String.class, String.class, String.class, UUID.class, java.util.Collection.class); } catch (NoSuchMethodException ignored) { createSystemMethod = null; }
            try { claimLimitMethod = mgr.getMethod("claimLimit", Class.forName("com.argutus.factions.model.Faction")); } catch (ReflectiveOperationException ignored) { claimLimitMethod = null; }
            // §54 (1.5.16): the ClaimVeto pre-claim read + Factions' own config (tiered claim prices live there).
            try { activeClaimVetoMethod = mgr.getMethod("activeClaimVeto", String.class, UUID.class, UUID.class); } catch (NoSuchMethodException ignored) { activeClaimVetoMethod = null; }
            try { pluginGetConfigMethod = plugin.getClass().getMethod("getConfig"); } catch (NoSuchMethodException ignored) { pluginGetConfigMethod = null; }
            try { mgrSaveMethod = mgr.getMethod("save"); } catch (NoSuchMethodException ignored) { mgrSaveMethod = null; }
            try { unitaryFreshMethod = plugin.getClass().getMethod("unitarySharedRecordFresh", UUID.class); } catch (NoSuchMethodException ignored) { unitaryFreshMethod = null; }
            try { unitaryClaimMethod = plugin.getClass().getMethod("unitaryClaimDirectorAct", UUID.class, String.class, String.class); } catch (NoSuchMethodException ignored) { unitaryClaimMethod = null; }
            try { claimOwnerField = mgr.getDeclaredField("claimOwner"); claimOwnerField.setAccessible(true); } catch (ReflectiveOperationException ignored) { claimOwnerField = null; }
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
            try { fSetHome = factionClass.getMethod("setHome", String.class, double.class, double.class, double.class, float.class, float.class); } catch (NoSuchMethodException ignored) { fSetHome = null; }
            try { fClaimTimes = factionClass.getMethod("claimTimes"); } catch (NoSuchMethodException ignored) { fClaimTimes = null; }
            resolved = true;
            ok = true;
            logger.info("ArgutusFactions hooked - claims/government/treasury layer live.");
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Genuine failure with a non-null manager in hand (real signature
            // problem) - this outcome IS cached.
            logger.warning("ArgutusFactions hook failed (" + e.getMessage() + ") - faction-dependent systems OFF.");
            resolved = true;
            ok = false;
            return false;
        }
    }

    public boolean available() { return resolve(); }

    // §34 (1.4.2): RetryableHook — the retry driver guarantees the
    // later call the lazy resolve() always depended on.
    @Override public String hookName() { return "ArgutusFactions"; }
    @Override public boolean attemptConnect() { return available(); }
    @Override public boolean isConnected() { return resolved && ok; }
    @Override public boolean isHardFailed() { return resolved && !ok; }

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

    /**
     * §71 (1.5.34): the faction id owning a claim KEY ("world:x:z")
     * straight from the claimOwner index — the Companies HQ claim
     * key resolves home government through this, with no Location
     * needed. Null when the claim is unowned or the index is down.
     */
    public UUID factionIdAtClaimKey(String claimKey) {
        if (!resolve() || claimOwnerField == null || claimKey == null || claimKey.isBlank()) return null;
        try {
            @SuppressWarnings("unchecked")
            Map<String, UUID> claimOwner = (Map<String, UUID>) claimOwnerField.get(manager);
            return claimOwner.get(claimKey);
        } catch (ReflectiveOperationException e) { return null; }
    }

    // ---------- Phase 9: system factions + programmatic claims ----------

    public boolean systemFoundingAvailable() { return available() && createSystemMethod != null; }

    /** Create a system faction via FactionManager.createSystemFaction (civil-war/seed path — no physical founder). */
    public FactionInfo createSystemFaction(String name, String governmentId, String title, UUID leaderId, java.util.Collection<UUID> members) {
        if (!resolve() || createSystemMethod == null) return null;
        try {
            Object f = createSystemMethod.invoke(manager, name, governmentId, title, leaderId,
                    members == null ? List.of() : members);
            return info(f, null);
        } catch (ReflectiveOperationException e) {
            logger.warning("createSystemFaction failed: " + e.getMessage());
            return null;
        }
    }

    /** Factions' own claim limit for a faction (government-aware), or -1 when unavailable. */
    public int claimLimitOf(UUID factionId) {
        if (!resolve() || claimLimitMethod == null) return -1;
        try {
            Object f = byIdMethod.invoke(manager, factionId);
            if (f == null) return -1;
            return ((Number) claimLimitMethod.invoke(manager, f)).intValue();
        } catch (ReflectiveOperationException e) { return -1; }
    }

    /** Set a faction's home point (Faction.setHome). */
    public boolean setFactionHome(UUID factionId, Location loc) {
        if (!resolve() || fSetHome == null || loc == null) return false;
        try {
            Object f = byIdMethod.invoke(manager, factionId);
            if (f == null) return false;
            fSetHome.invoke(f, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());
            if (mgrSaveMethod != null) mgrSaveMethod.invoke(manager);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public enum ClaimResult { CLAIMED, ALREADY_OWNED, CLAIMED_BY_OTHER, AT_CAP, UNAVAILABLE }

    /**
     * The pure claim gate (§43): ownership, then cap — and nothing
     * else. There is NO adjacency term. Tyler's enclaves ruling
     * (2026-11-28 20:45) took contiguity out of ArgutusFactions
     * 1.6.3, and this hook's own inline copy of the rule is removed
     * here so Director-bought claims live under the same law as
     * hand claims. Returns the refusal, or CLAIMED when the gate
     * passes and the caller may perform the claim bookkeeping.
     * claimCap < 0 means no cap (the claimForFaction contract).
     */
    static ClaimResult claimGate(UUID factionId, UUID owner, int claimCount, int claimCap) {
        if (factionId.equals(owner)) return ClaimResult.ALREADY_OWNED;
        if (owner != null) return ClaimResult.CLAIMED_BY_OTHER;
        if (claimCap >= 0 && claimCount >= claimCap) return ClaimResult.AT_CAP;
        return ClaimResult.CLAIMED;
    }

    /**
     * Programmatic claim for a faction with NO Player actor (the Director's
     * territory step + leader-approved player-faction claims). Mirrors
     * FactionManager.claimChunk's bookkeeping (claims set + claimTimes +
     * claimOwner index + save) minus the Player payment/message path —
     * the CALLER withdraws the claim cost from the treasury first.
     * No contiguity is required (§43): enclaves, colonies and exclaves
     * are legal claims, exactly as in claimChunk since Factions 1.6.3.
     */
    @SuppressWarnings("unchecked")
    public ClaimResult claimForFaction(UUID factionId, Location loc, int claimCap) {
        if (!resolve() || loc == null || claimOwnerField == null) return ClaimResult.UNAVAILABLE;
        try {
            Object f = byIdMethod.invoke(manager, factionId);
            if (f == null) return ClaimResult.UNAVAILABLE;
            String key = loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4);
            Map<String, UUID> claimOwner = (Map<String, UUID>) claimOwnerField.get(manager);
            UUID owner = claimOwner.get(key);
            Set<String> claims = (Set<String>) fClaims.invoke(f);
            ClaimResult gate = claimGate(factionId, owner, claims.size(), claimCap);
            if (gate != ClaimResult.CLAIMED) return gate;
            claims.add(key);
            if (fClaimTimes != null) ((Map<String, Long>) fClaimTimes.invoke(f)).put(key, System.currentTimeMillis());
            claimOwner.put(key, factionId);
            if (mgrSaveMethod != null) mgrSaveMethod.invoke(manager);
            return ClaimResult.CLAIMED;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("claimForFaction failed: " + e.getMessage());
            return ClaimResult.UNAVAILABLE;
        }
    }

    /**
     * §54 (1.5.16): the ClaimVeto gate — the FIRST gate of a hand
     * claim (FactionManager.claimChunk), read through Factions'
     * public activeClaimVeto. True when a discovered structure's
     * first-refusal window currently vetoes this faction claiming
     * the chunk at loc. The claimer player is the faction's leader
     * (the Director acts for the faction; a charter the leader
     * personally holds is the holder claiming its own find, exactly
     * as a hand claim by the leader would read). False when the
     * veto read is unavailable through the hook — ownership and cap
     * still bind inside claimForFaction.
     */
    public boolean claimVetoed(UUID factionId, UUID claimerPlayerId, Location loc) {
        if (!resolve() || activeClaimVetoMethod == null || loc == null || loc.getWorld() == null) return false;
        try {
            String key = loc.getWorld().getName() + ":" + (loc.getBlockX() >> 4) + ":" + (loc.getBlockZ() >> 4);
            return activeClaimVetoMethod.invoke(manager, key, factionId, claimerPlayerId) != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("activeClaimVeto read failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * §54 (1.5.16): what Factions would charge this faction for its
     * next claim — the TIERED cost, priced LIVE from Factions' own
     * config (land.claim-cost-tier1/2/3; land.claim-cost is the
     * tier-3 fallback default, exactly as FactionManager.claimChunk
     * reads them) and Factions' founding exemption, through
     * ClaimPurchaseMath's mirror of ClaimCost. Returns -1 when the
     * price cannot be read — the caller must NOT guess a price.
     */
    public double claimCostFor(UUID factionId) {
        if (!resolve() || factionsPlugin == null || pluginGetConfigMethod == null) return -1;
        try {
            Object f = byIdMethod.invoke(manager, factionId);
            if (f == null) return -1;
            int claims = ((Set<?>) fClaims.invoke(f)).size();
            Object cfg = pluginGetConfigMethod.invoke(factionsPlugin);
            if (cfg == null) return -1;
            Method getDouble = cfg.getClass().getMethod("getDouble", String.class, double.class);
            double legacy = ((Number) getDouble.invoke(cfg, "land.claim-cost", 50.0)).doubleValue();
            double t1 = ((Number) getDouble.invoke(cfg, "land.claim-cost-tier1", 25.0)).doubleValue();
            double t2 = ((Number) getDouble.invoke(cfg, "land.claim-cost-tier2", 40.0)).doubleValue();
            double t3 = ((Number) getDouble.invoke(cfg, "land.claim-cost-tier3", legacy)).doubleValue();
            return com.argutus.npcs.logic.ClaimPurchaseMath.chargeFor(claims, t1, t2, t3);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("claimCostFor failed: " + e.getMessage());
            return -1;
        }
    }

    /** Max grid steps the expansion search walks from a faction's land (§43). */
    static final int EXPANSION_SEARCH_STEPS = 32;

    private static long packChunk(int cx, int cz) { return ((long) cx << 32) | (cz & 0xffffffffL); }

    /**
     * The nearest unclaimed chunk to a faction's land (§43), as
     * {cx, cz}: a multi-source BFS over the chunk grid from the
     * faction's own claims in the world (seeds sorted, neighbours in
     * a fixed order — the offer is deterministic). Adjacent chunks
     * sit at distance 1 and are still offered first, preserving the
     * callers' preference order, but adjacency is no longer
     * REQUIRED: with enclaves legal the walk crosses claimed and
     * foreign land alike and offers the first UNCLAIMED chunk it
     * reaches, up to EXPANSION_SEARCH_STEPS steps out. Returns null
     * when the faction holds no land in the world or every chunk
     * within reach is claimed.
     */
    static int[] nearestUnclaimedChunk(Set<String> claims, Map<String, UUID> claimOwner, String worldName) {
        List<int[]> own = new ArrayList<>();
        for (String key : claims) {
            String[] parts = key.split(":");
            if (parts.length != 3 || !parts[0].equals(worldName)) continue;
            try { own.add(new int[]{Integer.parseInt(parts[1]), Integer.parseInt(parts[2])}); }
            catch (NumberFormatException ignored) { }
        }
        if (own.isEmpty()) return null;
        own.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        for (int[] c : own) if (seen.add(packChunk(c[0], c[1]))) queue.add(new int[]{c[0], c[1], 0});
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            int cx = cur[0], cz = cur[1], dist = cur[2];
            if (dist > 0 && !claimOwner.containsKey(worldName + ":" + cx + ":" + cz)) return new int[]{cx, cz};
            if (dist >= EXPANSION_SEARCH_STEPS) continue;
            for (int[] d : dirs) {
                int nx = cx + d[0], nz = cz + d[1];
                if (seen.add(packChunk(nx, nz))) queue.add(new int[]{nx, nz, dist + 1});
            }
        }
        return null;
    }

    /** The nearest unclaimed chunk to a faction's land (for expansion/queueing) — adjacent preferred, enclaves allowed (§43) — or null. */
    public Location nextExpansionLocation(UUID factionId, org.bukkit.World world) {
        if (!resolve() || claimOwnerField == null || world == null) return null;
        try {
            Object f = byIdMethod.invoke(manager, factionId);
            if (f == null) return null;
            Set<String> claims = (Set<String>) fClaims.invoke(f);
            @SuppressWarnings("unchecked")
            Map<String, UUID> claimOwner = (Map<String, UUID>) claimOwnerField.get(manager);
            int[] target = nearestUnclaimedChunk(claims, claimOwner, world.getName());
            if (target == null) return null;
            int bx = target[0] * 16 + 8, bz = target[1] * 16 + 8;
            return new Location(world, bx, world.getHighestBlockYAt(bx, bz) + 1, bz);
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    // ---------- Phase 9 wave 2: membership, ranks, government, relations ----------

    private Method fMembers, fSetLeader, fSetGovernment, mgrSetRelation, mgrRelationBetween, mgrSave2;
    private Class<?> rankClass, relationClass;
    private java.lang.reflect.Field mdRank, mdJoinedAt, mdContribution;
    private Object militaryHookObj; private Method mhPlayerRank, mhPlayerArrears, mhActiveSoldiers, mhEspionage;
    private boolean wave2Resolved;
    // §39 (1.5.4, audit MED-3): wave-2 follows the §34 transient
    // discipline — wave2Resolved is set only after the core member
    // seam actually resolves; a genuine signature failure against an
    // enabled Factions hard-caches (wave2HardFailed); the military
    // sub-hook is its own seam (null return = transient, retried by
    // use sites and by the FactionsSubSeams driver slot).
    private boolean wave2HardFailed;
    private boolean wave2MilitaryHardFailed;
    private boolean wave2MilitaryNullWarned;

    private boolean resolveWave2() {
        if (wave2Resolved) return fMembers != null;
        if (wave2HardFailed) return false;
        // Only cache once the base hook is live - a not-yet-ready Factions is
        // transient and must not permanently disable the wave-2 seam (1.3.3).
        if (!resolve()) return false;
        try {
            Class<?> factionClass = Class.forName("com.argutus.factions.model.Faction");
            Method members = factionClass.getMethod("members");
            Class<?> rankC = Class.forName("com.argutus.factions.model.Rank");
            Class<?> mdClass = Class.forName("com.argutus.factions.model.Faction$MemberData");
            java.lang.reflect.Field rankF = mdClass.getField("rank");
            java.lang.reflect.Field joinedF = mdClass.getField("joinedAt");
            java.lang.reflect.Field contribF = mdClass.getField("lifetimeContribution");
            // Core seam resolved — only NOW commit the fields and latch.
            fMembers = members;
            rankClass = rankC;
            mdRank = rankF;
            mdJoinedAt = joinedF;
            mdContribution = contribF;
            try { fSetLeader = factionClass.getMethod("setLeader", UUID.class); } catch (NoSuchMethodException ignored) {}
            try { fSetGovernment = factionClass.getMethod("setGovernmentId", String.class); } catch (NoSuchMethodException ignored) {}
            Class<?> mgr = manager.getClass();
            try { relationClass = Class.forName("com.argutus.factions.model.Relation"); } catch (ReflectiveOperationException ignored) {}
            if (relationClass != null) {
                try { mgrSetRelation = mgr.getMethod("setRelation", factionClass, factionClass, relationClass); } catch (NoSuchMethodException ignored) {}
                try { mgrRelationBetween = mgr.getMethod("relationBetween", factionClass, factionClass); } catch (NoSuchMethodException ignored) {}
            }
            try { mgrSave2 = mgr.getMethod("save"); } catch (NoSuchMethodException ignored) {}
            wave2Resolved = true;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Genuine signature failure against an ENABLED Factions with
            // its manager in hand — cached (§34), with a log line.
            wave2HardFailed = true;
            logger.warning("Factions wave-2 hook failed (" + e.getMessage()
                    + ") - membership/rank wave-2 seams OFF (cached genuine failure).");
            return false;
        }
    }

    /** §39 (MED-3): cached-state reads for the FactionsSubSeams driver slot (no attempt triggered). */
    public boolean wave2Connected() { return wave2Resolved && fMembers != null; }
    public boolean wave2HardFailed() { return wave2HardFailed; }
    public boolean retryWave2() { return resolveWave2(); }

    /**
     * §39 (MED-3): the wave-2 military sub-hook (plugin-class seam:
     * ArgutusFactions#militaryHook), resolved independently of the
     * member seam. A null militaryHook() return is the enable race —
     * TRANSIENT, never cached; a reflective signature failure against
     * the returned object hard-caches for this sub-seam only.
     */
    private boolean resolveWave2Military() {
        if (militaryHookObj != null) return true;
        if (wave2MilitaryHardFailed) return false;
        if (!resolve()) return false;
        try {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
            if (plugin == null) return false;
            Object hook = plugin.getClass().getMethod("militaryHook").invoke(plugin);
            if (hook == null) {
                if (!wave2MilitaryNullWarned) {
                    wave2MilitaryNullWarned = true;
                    logger.info("Factions militaryHook() returned null (enable race) - wave-2 military seam will retry.");
                }
                return false;
            }
            Method pr = hook.getClass().getMethod("playerRank", UUID.class, UUID.class);
            Method pa = hook.getClass().getMethod("playerArrears", UUID.class, UUID.class);
            Method as = hook.getClass().getMethod("activeSoldiers", UUID.class);
            Method es = hook.getClass().getMethod("espionageAccessLevel", UUID.class, UUID.class);
            militaryHookObj = hook;
            mhPlayerRank = pr;
            mhPlayerArrears = pa;
            mhActiveSoldiers = as;
            mhEspionage = es;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            wave2MilitaryHardFailed = true;
            logger.warning("Factions wave-2 military seam failed (" + e.getMessage()
                    + ") - military reads via FactionsHook OFF (cached genuine failure).");
            return false;
        }
    }

    /** §39 (MED-3): cached-state reads for the driver slot (no attempt triggered). */
    public boolean wave2MilitaryConnected() { return militaryHookObj != null; }
    public boolean wave2MilitaryHardFailed() { return wave2MilitaryHardFailed; }

    private Object rawFaction(UUID factionId) {
        if (!resolve() || factionId == null) return null;
        try { return byIdMethod.invoke(manager, factionId); } catch (ReflectiveOperationException e) { return null; }
    }

    private void saveMgr() { try { if (mgrSave2 != null) mgrSave2.invoke(manager); } catch (ReflectiveOperationException ignored) {} }

    /** Player members of a faction: uuid -> rank name (empty when the hook is unavailable). */
    @SuppressWarnings("unchecked")
    public Map<UUID, String> playerMembers(UUID factionId) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if (!resolveWave2()) return out;
        Object f = rawFaction(factionId);
        if (f == null) return out;
        try {
            Map<UUID, Object> ms = (Map<UUID, Object>) fMembers.invoke(f);
            for (var e : ms.entrySet()) {
                Object rank = mdRank.get(e.getValue());
                out.put(e.getKey(), rank == null ? "RECRUIT" : rank.toString());
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return out;
    }

    public String rankOf(UUID factionId, UUID player) { return playerMembers(factionId).get(player); }

    /** Epoch millis the player joined the faction (0 when unknown). */
    public long joinedAt(UUID factionId, UUID player) {
        if (!resolveWave2()) return 0;
        Object f = rawFaction(factionId);
        if (f == null) return 0;
        try {
            @SuppressWarnings("unchecked") Map<UUID, Object> ms = (Map<UUID, Object>) fMembers.invoke(f);
            Object md = ms.get(player);
            return md == null ? 0 : mdJoinedAt.getLong(md);
        } catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    /** Factions' lifetime money contribution record for a member — the readable taxes/contributions source (§25.2). */
    public double lifetimeContribution(UUID factionId, UUID player) {
        if (!resolveWave2()) return 0;
        Object f = rawFaction(factionId);
        if (f == null) return 0;
        try {
            @SuppressWarnings("unchecked") Map<UUID, Object> ms = (Map<UUID, Object>) fMembers.invoke(f);
            Object md = ms.get(player);
            return md == null ? 0 : mdContribution.getDouble(md);
        } catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    /** Set a member's rank on the Factions ladder (promotion/demotion execution). LEADER also moves faction leadership. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public boolean setMemberRank(UUID factionId, UUID player, String rankName) {
        if (!resolveWave2() || rankClass == null) return false;
        Object f = rawFaction(factionId);
        if (f == null) return false;
        try {
            Map<UUID, Object> ms = (Map<UUID, Object>) fMembers.invoke(f);
            Object md = ms.get(player);
            if (md == null) return false;
            Object rank = Enum.valueOf((Class<Enum>) rankClass, rankName.toUpperCase());
            mdRank.set(md, rank);
            if ("LEADER".equalsIgnoreCase(rankName) && fSetLeader != null) fSetLeader.invoke(f, player);
            saveMgr();
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    /** Remove a player from a faction's member map (expulsion execution). Returns false when absent/hook down. */
    @SuppressWarnings("unchecked")
    public boolean removeMember(UUID factionId, UUID player) {
        if (!resolveWave2()) return false;
        Object f = rawFaction(factionId);
        if (f == null) return false;
        try {
            Map<UUID, Object> ms = (Map<UUID, Object>) fMembers.invoke(f);
            boolean had = ms.remove(player) != null;
            if (had) saveMgr();
            return had;
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    /** Change a faction's government (ideology flip / coup shift — NPC factions only at the call sites). */
    public boolean setGovernment(UUID factionId, String governmentId) {
        if (!resolveWave2() || fSetGovernment == null) return false;
        Object f = rawFaction(factionId);
        if (f == null) return false;
        try { fSetGovernment.invoke(f, governmentId); saveMgr(); return true; }
        catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    /** Faction claims as "world:x:z" keys (civil-war edge-claim transfer source). */
    @SuppressWarnings("unchecked")
    public List<String> claimKeys(UUID factionId) {
        if (!resolve()) return List.of();
        Object f = rawFaction(factionId);
        if (f == null) return List.of();
        try {
            Set<String> claims = (Set<String>) fClaims.invoke(f);
            return claims == null ? List.of() : new ArrayList<>(claims);
        } catch (ReflectiveOperationException | RuntimeException e) { return List.of(); }
    }

    /** Move one claim key between factions in the claimOwner index + both claim sets (civil-war split). */
    @SuppressWarnings("unchecked")
    public boolean transferClaim(UUID fromId, UUID toId, String claimKey) {
        if (!resolve() || claimOwnerField == null) return false;
        try {
            Object from = rawFaction(fromId), to = rawFaction(toId);
            if (from == null || to == null) return false;
            Map<String, UUID> claimOwner = (Map<String, UUID>) claimOwnerField.get(manager);
            if (!fromId.equals(claimOwner.get(claimKey))) return false;
            Set<String> fromClaims = (Set<String>) fClaims.invoke(from);
            Set<String> toClaims = (Set<String>) fClaims.invoke(to);
            fromClaims.remove(claimKey); toClaims.add(claimKey);
            claimOwner.put(claimKey, toId);
            saveMgr();
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    /** Set the Factions relation between two factions (ALLY / ENEMY / NEUTRAL / TRUCE). False when no seam. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public boolean setRelation(UUID a, UUID b, String relationName) {
        if (!resolveWave2() || mgrSetRelation == null || relationClass == null) return false;
        Object fa = rawFaction(a), fb = rawFaction(b);
        if (fa == null || fb == null) return false;
        try {
            Object rel = Enum.valueOf((Class<Enum>) relationClass, relationName.toUpperCase());
            mgrSetRelation.invoke(manager, fa, fb, rel);
            saveMgr();
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    public String relationBetween(UUID a, UUID b) {
        if (!resolveWave2() || mgrRelationBetween == null) return "";
        Object fa = rawFaction(a), fb = rawFaction(b);
        if (fa == null || fb == null) return "";
        try {
            Object r = mgrRelationBetween.invoke(manager, fa, fb);
            return r == null ? "" : r.toString();
        } catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }

    // ---- MilitaryHook (Factions 1.5.0) + espionage access, reflective ----

    public boolean militaryAvailable() { return resolveWave2() && resolveWave2Military(); }

    /** A player's enlisted military rank in a faction ("" when not enlisted / hook down). */
    public String militaryRank(UUID factionId, UUID player) {
        if (!militaryAvailable()) return "";
        try { Object r = mhPlayerRank.invoke(militaryHookObj, factionId, player); return r == null ? "" : String.valueOf(r); }
        catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }

    /** Unpaid military wages owed to a player soldier — arrears feed coup pressure (§25.9/§7 crisis interplay). */
    public double militaryArrears(UUID factionId, UUID player) {
        if (!militaryAvailable()) return 0;
        try { Object r = mhPlayerArrears.invoke(militaryHookObj, factionId, player); return r instanceof Number n ? n.doubleValue() : 0; }
        catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    public int activeSoldiers(UUID factionId) {
        if (!militaryAvailable()) return 0;
        try { Object r = mhActiveSoldiers.invoke(militaryHookObj, factionId); return r instanceof Number n ? n.intValue() : 0; }
        catch (ReflectiveOperationException | RuntimeException e) { return 0; }
    }

    /** Best espionage access level name of actor inside target (NONE/BASIC/DEEP/...) — "" when the seam is absent. */
    public String espionageAccessLevel(UUID actorFactionId, UUID targetFactionId) {
        if (!militaryAvailable()) return "";
        try { Object r = mhEspionage.invoke(militaryHookObj, actorFactionId, targetFactionId); return r == null ? "" : r.toString(); }
        catch (ReflectiveOperationException | RuntimeException e) { return ""; }
    }

    // ---------- Traditions (Factions 1.6.0 plugin-class seam) ----------

    private Method pluginTraditionIdsMethod;
    private Object factionsPluginObj;
    // §39 (1.5.4, audit MED-4): the tradition seam follows the §34
    // transient discipline — pre-1.5.4 traditionSeamResolved latched
    // BEFORE the null check, so a first call with Factions
    // unresolvable left traditionIdsOf returning List.of() forever,
    // silently. Now: absent / not-yet-enabled is transient (logged
    // once, retried by use sites and the FactionsSubSeams driver
    // slot); only a genuine signature failure against an enabled
    // Factions hard-caches.
    private boolean traditionSeamHardFailed;
    private boolean traditionTransientWarned;

    private boolean resolveTraditionSeam() {
        if (pluginTraditionIdsMethod != null) return true;
        if (traditionSeamHardFailed) return false;
        Plugin p = Bukkit.getPluginManager().getPlugin("ArgutusFactions");
        if (p == null || !p.isEnabled()) {
            if (!traditionTransientWarned) {
                traditionTransientWarned = true;
                logger.info("Factions tradition seam not resolvable yet (plugin absent or not enabled) - tradition reads will retry.");
            }
            return false;
        }
        try {
            pluginTraditionIdsMethod = p.getClass().getMethod("traditionIdsOf", UUID.class);
            factionsPluginObj = p;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            traditionSeamHardFailed = true;
            logger.warning("Factions tradition seam failed (" + e.getMessage()
                    + ") - tradition reads OFF (cached genuine failure).");
            return false;
        }
    }

    /** §39 (MED-4): cached-state reads + driver entry point (no state change beyond one resolution attempt). */
    public boolean traditionSeamConnected() { return pluginTraditionIdsMethod != null; }
    public boolean traditionSeamHardFailed() { return traditionSeamHardFailed; }
    public boolean retryTraditionSeam() { return resolveTraditionSeam(); }

    /** Held tradition ids of a faction (ArgutusFactions#traditionIdsOf — empty when the seam/faction is absent). */
    @SuppressWarnings("unchecked")
    public List<String> traditionIdsOf(UUID factionId) {
        if (factionId == null) return List.of();
        if (!resolveTraditionSeam()) return List.of();
        try {
            Object v = pluginTraditionIdsMethod.invoke(factionsPluginObj, factionId);
            if (v instanceof List<?> list) {
                List<String> out = new ArrayList<>();
                for (Object o : list) if (o != null) out.add(String.valueOf(o));
                return out;
            }
            return List.of();
        } catch (ReflectiveOperationException | RuntimeException e) { return List.of(); }
    }

    /**
     * §82 (1.5.46): resolve the treasury unitary seam — the plugin's
     * unitary() service and its freshApply / writeThrough pair.
     * Resolved lazily and separately (the §71/§80 seam pattern in
     * CompaniesHook): a Factions without the methods is not an
     * error, it is the pre-unitary world, and the treasury path
     * below degrades to the local ledger exactly as before.
     */
    private boolean resolveUnitaryTreasury() {
        if (unitaryTreasuryResolved) return unitaryServiceMethod != null;
        if (!resolve() || factionsPlugin == null) return false;
        try {
            unitaryServiceMethod = factionsPlugin.getClass().getMethod("unitary");
            Object service = unitaryServiceMethod.invoke(factionsPlugin);
            if (service == null) { unitaryTreasuryResolved = true; return false; }
            Class<?> factionClass = Class.forName("com.argutus.factions.model.Faction");
            Class<?> managerClass = Class.forName("com.argutus.factions.FactionManager");
            unitaryFreshApplyMethod = service.getClass().getMethod("freshApply", factionClass, managerClass);
            unitaryWriteThroughMethod = service.getClass().getMethod("writeThrough", factionClass, managerClass);
            unitaryTreasuryResolved = true;
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // No unitary() at all (pre-1.6.12) is the expected absence;
            // a service without the pair is the same world. Either way:
            // local path, judged once, not retried per call.
            unitaryTreasuryResolved = true;
            unitaryServiceMethod = null;
            return false;
        }
    }

    /** §82: the unitary service instance, or null when the seam is absent. */
    private Object unitaryService() {
        if (!resolveUnitaryTreasury()) return null;
        try {
            return unitaryServiceMethod.invoke(factionsPlugin);
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    /**
     * §82: fresh-apply the shared record over the live faction
     * BEFORE judging or moving its money — Factions' own §5 judging
     * read. Returns false only when the seam is present but the
     * apply itself failed; the treasury callers treat that as
     * refuse-don't-guess (a half-applied record is never mutated
     * blind). No seam -> true (the local copy is all there is).
     */
    private boolean freshApplyTreasury(Object faction) {
        Object service = unitaryService();
        if (service == null) return true;
        try {
            unitaryFreshApplyMethod.invoke(service, faction, manager);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusFactions unitary fresh-apply failed (" + e.getMessage()
                    + ") - treasury movement refused rather than judged against a stale ledger.");
            return false;
        }
    }

    /**
     * §82: write the mutated faction back through the unitary
     * merge after a treasury movement, so NPC money lands on the
     * SHARED record the same moment it leaves the local ledger.
     * Best-effort by design: Factions' own save path runs the same
     * writeThrough, so a failure here is healed by Factions' next
     * save — but it is logged, never silent.
     */
    private void writeThroughTreasury(Object faction) {
        Object service = unitaryService();
        if (service == null) return;
        try {
            unitaryWriteThroughMethod.invoke(service, faction, manager);
        } catch (ReflectiveOperationException | RuntimeException e) {
            logger.warning("ArgutusFactions unitary write-through failed (" + e.getMessage()
                    + ") - the movement stands locally; Factions' save path will write it through.");
        }
    }

    /**
     * §82: the treasury balance as the SHARED record states it —
     * the wage day's judging read. Falls back to the local ledger
     * whenever the seam cannot speak (no unitary method, unitary
     * disabled, no shared record yet): in that world the local
     * copy is all there is, which is Factions' own doctrine.
     */
    public double treasuryBalanceFresh(UUID factionId) {
        if (!resolve()) return 0;
        if (unitaryFreshMethod != null && factionsPlugin != null) {
            try {
                Object rec = unitaryFreshMethod.invoke(factionsPlugin, factionId);
                if (rec != null) {
                    if (sharedTreasuryField == null) sharedTreasuryField = rec.getClass().getField("treasury");
                    return sharedTreasuryField.getDouble(rec);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) { /* fall through to the local read */ }
        }
        FactionInfo f = byId(factionId);
        return f == null ? 0 : f.treasuryBalance();
    }

    public boolean treasuryDeposit(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            if (!freshApplyTreasury(faction)) return false;
            Object t = fTreasury.invoke(faction);
            tDeposit.invoke(t, amount);
            writeThroughTreasury(faction);
            return true;
        } catch (ReflectiveOperationException e) { return false; }
    }

    public boolean treasuryWithdraw(UUID factionId, double amount) {
        if (!resolve() || amount <= 0) return false;
        try {
            Object faction = byIdMethod.invoke(manager, factionId);
            if (faction == null || !resolveTreasury(faction)) return false;
            // §82: judge the withdrawal against the FRESH shared
            // balance — fresh-apply first, then the balance check
            // below reads the ledger the shared record just set.
            if (!freshApplyTreasury(faction)) return false;
            Object t = fTreasury.invoke(faction);
            double bal = ((Number) tBalance.invoke(t)).doubleValue();
            if (bal < amount) return false;
            Object result = tWithdraw.invoke(t, amount);
            boolean done = !(result instanceof Boolean b) || b;
            if (done) writeThroughTreasury(faction);
            return done;
        } catch (ReflectiveOperationException e) { return false; }
    }
}
