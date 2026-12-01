package com.argutus.npcs;

import com.argutus.npcs.build.BuildEngine;
import com.argutus.npcs.build.SiteSurvey;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.AnnexMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.logic.TownMath;
import com.argutus.npcs.logic.VillageDiscoveryMath;
import com.argutus.npcs.logic.VillageMath;
import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcState;
import com.argutus.npcs.model.Town;
import com.argutus.npcs.store.NpcFactionStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * Village polities runtime (SPEC §64, 1.5.22 — Tyler 2026-11-29
 * 14:36/14:38/14:41/14:45 EST). Owns: free-village registration
 * (formation survey + a player walking in), the daily village beat
 * (stock rescan, census refill, leaning recomputes + church +
 * culture, force tracking, commissioned-build credit), peaceful
 * and forced annexation of villages through the §49 transfer
 * discipline, the founding union for new NPC factions, and the
 * player gift rails (treasury money, carried food) that feed the
 * MONEY and FOOD vectors with real flows.
 *
 * Every rule is judged in logic/VillageMath; this class gathers
 * facts and executes. Vanilla villagers are never touched: no
 * record is created for one, none is converted, deleted,
 * conscripted or paid — citizens are the plugin's own people and
 * arrive on the normal rails (the brief's named decision).
 *
 * The DAILY beat runs off a dayIndex watermark in TownStore, so
 * it may be invoked from the daily cycle AND every decisions pass
 * yet acts exactly once per day (the §63 tourism discipline).
 *
 * DISCOVERY is not part of that beat (1.5.37, §64.10): it fires
 * on player arrival events (join, chunk-crossing movement,
 * teleport, respawn) with the per-minute sweep as backstop,
 * throttled to one scan per player per chunk per day
 * (logic/VillageDiscoveryMath) — a player walking into a village
 * registers it when they arrive, as §64.3 promises, not at the
 * next 04:00 snapshot of whoever happens to be standing there.
 */
public final class VillageManager {
    private final NpcManager manager;

    public VillageManager(NpcManager manager) { this.manager = manager; }

    // ------------------------------------------------------------ config

    private org.bukkit.configuration.file.FileConfiguration cfg() { return manager.plugin().getConfig(); }
    public boolean enabled() { return cfg().getBoolean("villages.enabled", true); }
    private int minBeds() { return Math.max(1, cfg().getInt("villages.min-beds", 3)); }
    private int footprintRadius() { return Math.max(0, cfg().getInt("villages.footprint-radius-chunks", 1)); }
    private double proximityRange() { return cfg().getDouble("villages.proximity-range-blocks", 96); }
    private double threshold() { return cfg().getDouble("villages.annex-threshold", 100); }
    private double margin() { return cfg().getDouble("villages.annex-margin", 25); }
    private double proximityCap() { return cfg().getDouble("villages.proximity-cap", 30); }
    private double foodDecay() { return cfg().getDouble("villages.food-decay-per-day", 0.90); }
    private double foodPtsPerUnit() { return cfg().getDouble("villages.food-points-per-unit", 0.5); }
    private double foodCapPts() { return cfg().getDouble("villages.food-cap", 60); }
    private double religionPerDay() { return cfg().getDouble("villages.religion-points-per-day", 2); }
    private double religionCap() { return cfg().getDouble("villages.religion-cap", 60); }
    private double buildingPerValue() { return cfg().getDouble("villages.building-points-per-100-value", 2) / 100.0; }
    private double buildingCap() { return cfg().getDouble("villages.building-cap", 60); }
    private double kinshipPerResident() { return cfg().getDouble("villages.kinship-points-per-resident", 2); }
    private double kinshipCap() { return cfg().getDouble("villages.kinship-cap", 20); }
    private double buyoutMultiple() { return cfg().getDouble("villages.buyout-multiple", 1.0); }
    private double bedValue() { return cfg().getDouble("villages.bed-appraisal", 25); }
    private double houseValue() { return cfg().getDouble("villages.house-appraisal", 60); }
    private double needsModifier() { return cfg().getDouble("villages.needs-modifier", 1.5); }
    private int forceDaysRequired() { return Math.max(1, cfg().getInt("villages.force-days", 3)); }
    private int unrestDays() { return Math.max(0, cfg().getInt("villages.unrest-days", 7)); }
    private double exportCapValue() { return cfg().getDouble("villages.export-cap-value", 25); }
    private double pressureMax() { return cfg().getDouble("villages.culture-pressure-max", 10); }
    private double relayFactor() { return cfg().getDouble("villages.culture-relay-factor", 0.5); }
    private double heritagePerDay() { return cfg().getDouble("villages.culture-heritage-per-day", 1.0); }
    private double heritageDecay() { return cfg().getDouble("villages.culture-heritage-decay-per-day", 0.05); }
    private long floorDays() { return Math.max(1, cfg().getLong("villages.culture-floor-days", 30)); }
    private double floorFraction() { return cfg().getDouble("villages.culture-floor-fraction", 0.25); }
    private double flipMargin() { return cfg().getDouble("villages.culture-flip-margin", 1.5); }
    private int flipDays() { return Math.max(1, cfg().getInt("villages.culture-flip-days", 7)); }
    private double churchPresencePct() { return cfg().getDouble("villages.church-presence-percent", 10); }
    private int churchContestedDays() { return Math.max(0, cfg().getInt("villages.church-contested-days", 2)); }

    private long day() { return manager.town().dayIndex; }
    private TownManager towns() { return manager.towns(); }

    // ------------------------------------------------------------ lookup

    public List<Town> freeVillages() {
        List<Town> out = new ArrayList<>();
        for (Town t : manager.town().towns) if (t.village && !t.dissolved) out.add(t);
        return out;
    }

    /** Village-scope = a free village OR a town that began as one (stock/census/culture/church live on). */
    public static boolean villageScope(Town t) { return t != null && (t.village || t.villageOrigin); }

    public boolean unrestActive(Town t) { return t != null && VillageMath.unrestActive(t.unrestUntilDay, day()); }

    /** Citizens (any owner) whose bedRef is one of this town's village beds — its resident congregation and kinship base. */
    public List<NpcRecord> residentsOf(Town t) {
        List<NpcRecord> out = new ArrayList<>();
        if (t == null || t.villageBedRefs.isEmpty()) return out;
        Set<String> beds = new HashSet<>(t.villageBedRefs);
        for (NpcRecord r : manager.records()) {
            if (r.kind() != NpcKind.CITIZEN) continue;
            if (r.state() == NpcState.DEAD || r.state() == NpcState.QUIT) continue;
            if (beds.contains(r.bedRef())) out.add(r);
        }
        return out;
    }

    public int beddedInVillage(Town t, List<NpcRecord> citizens) {
        if (t == null || t.villageBedRefs.isEmpty()) return 0;
        Set<String> beds = new HashSet<>(t.villageBedRefs);
        int n = 0;
        for (NpcRecord r : citizens) if (beds.contains(r.bedRef())) n++;
        return n;
    }

    // ------------------------------------------------------------ registration

    /**
     * Register a discovered village as a free polity. Dedupe law:
     * no new village within two footprints of an existing town
     * center (any allegiance) — one ground, one polity. Returns
     * the new town, or null when deduped / not a village.
     */
    public Town registerVillage(World world, int x, int z, SiteSurvey.VillageScan scan, String source) {
        if (!enabled() || scan == null || world == null) return null;
        Location bell = BuildEngine.parseLoc(scan.bellRef());
        if (bell == null) return null;
        double dedupe = (2 * footprintRadius() + 1) * 16.0 * 2;
        for (Town t : manager.town().towns) {
            if (t.dissolved || t.centerRef == null || t.centerRef.isBlank()) continue;
            if (LocRef.distance(t.centerRef, scan.bellRef()) < dedupe) return null;
        }
        Town t = new Town();
        t.id = UUID.randomUUID().toString();
        t.factionId = "";
        long seed = VillageMath.seedFor(world.getName(), bell.getBlockX(), bell.getBlockZ());
        t.name = VillageMath.villageName(seed, towns().allTownNames(null));
        t.centerRef = scan.bellRef();
        t.capital = false;
        t.foundedDay = day();
        t.discoveredDay = day();
        t.villageStockDay = day();
        t.village = true;
        t.villageOrigin = true;
        t.villageBeds = scan.beds();
        t.villageHouses = scan.houses();
        t.villageBedRefs = new ArrayList<>(scan.bedRefs());
        t.villageCensus = new LinkedHashMap<>(scan.census());
        t.churchPresent = scan.churchPresent();
        t.villagePurse = VillageMath.seedPurse(seed);
        t.villageFood = VillageMath.seedFood(seed);
        // Culture starts BLANK (Tyler 14:41 correction): no seeded pick, no
        // native type — the first culture this village ever carries is copied.
        manager.town().towns.add(t);
        NpcEvents.emit(manager.plugin(), "village", t.name, "-",
                "The free village of " + t.name + " now stands on the map — " + t.villageBeds + " beds, "
                        + t.villageHouses + " houses, no faction, no culture but its own rooftops ("
                        + source + ").");
        manager.plugin().getLogger().info("§64 village registered: " + t.name + " at " + t.centerRef
                + " (beds " + t.villageBeds + ", houses " + t.villageHouses + ", census " + t.villageCensus + ")");
        manager.save();
        return t;
    }

    // ------------------------------------------------------------ discovery (§64.10, 1.5.37)

    /** One player's last completed discovery scan (throttle mark; in-memory — a restart simply re-arms). */
    private static final class ScanMark {
        final String chunkKey;
        final long day;
        ScanMark(String chunkKey, long day) { this.chunkKey = chunkKey; this.day = day; }
    }

    private final Map<UUID, ScanMark> discoveryMarks = new HashMap<>();

    /**
     * Player-proximity discovery for one player at their current
     * position: a village a player walks into registers the same
     * way (loaded chunks only). Watermark-free by design — the
     * daily village watermark is never consulted; the only gate
     * is the per-player/per-chunk/per-day throttle
     * (VillageDiscoveryMath). A scan that throws (unloaded or
     * torn ground) leaves the player UNMARKED, so the next
     * trigger retries — a failed look never spends the day.
     */
    public void discoverForPlayer(Player p) {
        if (p == null) return;
        discoverAt(p, p.getLocation());
    }

    /** Discovery judged at an explicit position (respawn: the respawn point, not the death point). */
    public void discoverAt(Player p, Location at) {
        if (!enabled() || p == null || at == null || at.getWorld() == null) return;
        String key = VillageDiscoveryMath.chunkKey(at.getWorld().getName(), at.getBlockX() >> 4, at.getBlockZ() >> 4);
        ScanMark mark = discoveryMarks.get(p.getUniqueId());
        if (!VillageDiscoveryMath.shouldScan(mark == null ? null : mark.chunkKey, mark == null ? -1 : mark.day, key, day())) return;
        SiteSurvey.VillageScan scan;
        try { scan = manager.siteSurvey().scanVillage(at.getWorld(), at.getBlockX(), at.getBlockZ(), minBeds()); }
        catch (RuntimeException e) { return; }
        discoveryMarks.put(p.getUniqueId(), new ScanMark(key, day()));
        if (scan != null) registerVillage(at.getWorld(), at.getBlockX(), at.getBlockZ(), scan, "found by " + p.getName());
    }

    /** The watermark-free discovery sweep over everyone online (the per-minute backstop; throttled per player). */
    public void discoverAllPlayers() {
        if (!enabled()) return;
        for (Player p : Bukkit.getOnlinePlayers()) discoverForPlayer(p);
    }

    // ------------------------------------------------------------ the daily beat

    public void dailyVillages() {
        if (!enabled() || !manager.factions().available()) return;
        var store = manager.town();
        if (store.lastVillageDay == day()) return; // watermark: once per dayIndex, whichever surface calls first
        store.lastVillageDay = day();
        boolean changed = false;
        // §64.10 (1.5.37): discovery is NOT done here any more — it has its own
        // event + minute-sweep triggers (discoverForPlayer/discoverAllPlayers),
        // so a walk-in registers when it happens, not at this beat's snapshot.
        for (Town t : new ArrayList<>(store.towns)) {
            if (t.dissolved) continue;
            if (t.village) changed |= freeVillageBeat(t);
            if (villageScope(t)) { cultureBeat(t); churchBeat(t); }
            if (t.village) changed = true;
        }
        if (changed) manager.save();
    }

    /** One free village's day: rescan, refill, leaning recomputes, build credit, force tracking. */
    private boolean freeVillageBeat(Town t) {
        rescanIfLoaded(t);
        // Refill from the actual census (Tyler 14:45), priced on the §50 rail.
        Double wheat = manager.marketPrices().priceFor("WHEAT");
        double wheatPrice = wheat != null ? wheat : 0.5;
        var refill = VillageMath.dailyRefill(t.villageCensus, wheatPrice, exportCapValue());
        t.villageFood = Math.min(VillageMath.foodCap(t.villageBeds), t.villageFood + refill.foodUnits());
        t.villagePurse = Math.min(VillageMath.purseCap(), round2(t.villagePurse + refill.exportValue()));
        // Gratitude fades before today's flows are judged.
        VillageMath.decayFood(t.leaning, foodDecay());
        recomputeProximityAndKinship(t);
        creditCompletedBuilds(t);
        trackForce(t);
        return true;
    }

    /** Rescan the stock when — and only when — every footprint chunk is loaded. Unloaded means "keep last count". */
    private void rescanIfLoaded(Town t) {
        Location center = BuildEngine.parseLoc(t.centerRef);
        if (center == null || center.getWorld() == null) return;
        World w = center.getWorld();
        int ccx = center.getBlockX() >> 4, ccz = center.getBlockZ() >> 4;
        for (int cx = ccx - 1; cx <= ccx + 1; cx++)
            for (int cz = ccz - 1; cz <= ccz + 1; cz++)
                if (!w.isChunkLoaded(cx, cz)) return; // partial knowledge never shrinks the stock
        SiteSurvey.VillageScan scan;
        try { scan = manager.siteSurvey().scanVillage(w, center.getBlockX(), center.getBlockZ(), 1); }
        catch (RuntimeException e) { return; }
        t.villageStockDay = day();
        if (scan == null) {
            // Fully loaded and no village left: the place stands ruined. Stock falls to zero honestly.
            if (t.villageBeds > 0) manager.plugin().getLogger().info("§64: the village of " + t.name + " stands ruined — its beds and bell are gone.");
            t.villageBeds = 0; t.villageHouses = 0; t.villageBedRefs = new ArrayList<>();
            t.churchPresent = false; t.churchFaith = "";
            return;
        }
        t.villageBeds = scan.beds();
        t.villageHouses = scan.houses();
        t.villageBedRefs = new ArrayList<>(scan.bedRefs());
        t.villageCensus = new LinkedHashMap<>(scan.census());
        t.churchPresent = scan.churchPresent();
        if (!t.churchPresent) { t.churchFaith = ""; t.churchContestedFaith = ""; }
    }

    /** PROXIMITY and KINSHIP are stocks, not flows — judged fresh each day and SET, never accrued. */
    private void recomputeProximityAndKinship(Town t) {
        // Proximity: the nearest town of each faction within range.
        Map<String, Double> best = new HashMap<>();
        for (var f : manager.factions().allFactions()) {
            for (Town ft : towns().townsOf(f.id())) {
                if (ft.centerRef == null || ft.centerRef.isBlank()) continue;
                double d = LocRef.distance(t.centerRef, ft.centerRef);
                if (d >= Double.MAX_VALUE / 2) continue;
                best.merge(f.id().toString(), d, Math::min);
            }
        }
        // Clear yesterday's proximity for factions no longer near (set semantics).
        List<String> stale = new ArrayList<>();
        for (String k : t.leaning.keySet()) if (k.endsWith("|" + VillageMath.Vector.PROXIMITY.name())) stale.add(k);
        for (String k : stale) t.leaning.remove(k);
        for (var e : best.entrySet()) {
            double pts = VillageMath.proximityPoints(e.getValue(), proximityRange(), proximityCap());
            VillageMath.setPoints(t.leaning, e.getKey(), VillageMath.Vector.PROXIMITY, pts, proximityCap());
        }
        // Kinship: faction citizens resident here (bedRef in the village), children born here double.
        Map<String, int[]> byFaction = new HashMap<>(); // factionId -> [residents, children]
        for (NpcRecord r : residentsOf(t)) {
            if (r.ownerType() != com.argutus.npcs.model.OwnerType.FACTION) continue;
            int[] agg = byFaction.computeIfAbsent(r.ownerId(), k -> new int[2]);
            agg[0]++;
            // "Born there": the record's anchor is the village ground and the citizen is a child of the town's lines.
            if (manager.isChild(r) || r.ageDays() < 18) agg[1]++;
        }
        List<String> staleK = new ArrayList<>();
        for (String k : t.leaning.keySet()) if (k.endsWith("|" + VillageMath.Vector.KINSHIP.name())) staleK.add(k);
        for (String k : staleK) t.leaning.remove(k);
        for (var e : byFaction.entrySet()) {
            double pts = VillageMath.kinshipPoints(e.getValue()[0], e.getValue()[1], kinshipPerResident(), kinshipCap());
            VillageMath.setPoints(t.leaning, e.getKey(), VillageMath.Vector.KINSHIP, pts, kinshipCap());
        }
    }

    /** BUILDING vector: commissioned projects completed inside the footprint, credited once each, at the §21 flat reference value. */
    private void creditCompletedBuilds(Town t) {
        for (Map<String, Object> p : manager.town().projects) {
            if (!"COMPLETE".equals(String.valueOf(p.get("state")))) continue;
            if (!"BUILDING".equals(String.valueOf(p.getOrDefault("kind", "BUILDING")))) continue;
            String pid = String.valueOf(p.get("id"));
            if (t.villageCreditedBuilds.contains(pid)) continue;
            String origin = String.valueOf(p.getOrDefault("origin", ""));
            double d = LocRef.distance(t.centerRef, origin);
            if (d >= Double.MAX_VALUE / 2 || d > 48) continue;
            String fid = String.valueOf(p.getOrDefault("faction-id", ""));
            if (fid.isBlank()) continue;
            String blocks = String.valueOf(p.getOrDefault("blocks", ""));
            int blockCount = blocks.isBlank() ? 0 : blocks.split(" ").length;
            double value = blockCount * 2.0; // §21 flat reference — the same basis Director contracts price from
            double pts = value * buildingPerValue() * VillageMath.needsModifier(t.villageCensus, VillageMath.Vector.BUILDING, needsModifier());
            VillageMath.accrue(t.leaning, fid, VillageMath.Vector.BUILDING, pts, buildingCap());
            t.villageCreditedBuilds.add(pid);
        }
    }

    /** FORCE tracking: who holds the center + a majority of the footprint, and for how many consecutive days. */
    private void trackForce(Town t) {
        Location center = BuildEngine.parseLoc(t.centerRef);
        if (center == null || center.getWorld() == null) return;
        int radius = footprintRadius();
        int total = VillageMath.footprintChunks(radius);
        Map<String, Integer> held = new HashMap<>();
        String centerHolder = "";
        int ccx = center.getBlockX() >> 4, ccz = center.getBlockZ() >> 4;
        for (int cx = ccx - radius; cx <= ccx + radius; cx++) {
            for (int cz = ccz - radius; cz <= ccz + radius; cz++) {
                Location at = new Location(center.getWorld(), cx * 16 + 8, center.getBlockY(), cz * 16 + 8);
                var owner = manager.factions().claimOwnerAt(at);
                if (owner == null) continue;
                held.merge(owner.id().toString(), 1, Integer::sum);
                if (cx == ccx && cz == ccz) centerHolder = owner.id().toString();
            }
        }
        String ripe = "";
        for (var e : held.entrySet()) {
            if (e.getKey().equals(centerHolder) && VillageMath.majorityHeld(e.getValue(), total)) { ripe = e.getKey(); break; }
        }
        if (!ripe.isBlank() && ripe.equals(t.forceHolder)) t.forceDays++;
        else { t.forceHolder = ripe; t.forceDays = ripe.isBlank() ? 0 : 1; }
    }

    /** The live force judgement for one faction (execution-time re-judge, §49 discipline). */
    public boolean forceReadyFor(Town t, FactionsHook.FactionInfo f) {
        if (f == null || !f.id().toString().equals(t.forceHolder)) return false;
        Location center = BuildEngine.parseLoc(t.centerRef);
        if (center == null) return false;
        var owner = manager.factions().claimOwnerAt(center);
        if (owner == null || !owner.id().equals(f.id())) return false;
        int total = VillageMath.footprintChunks(footprintRadius());
        int heldCount = 0;
        int ccx = center.getBlockX() >> 4, ccz = center.getBlockZ() >> 4;
        int radius = footprintRadius();
        for (int cx = ccx - radius; cx <= ccx + radius; cx++)
            for (int cz = ccz - radius; cz <= ccz + radius; cz++) {
                var o = manager.factions().claimOwnerAt(new Location(center.getWorld(), cx * 16 + 8, center.getBlockY(), cz * 16 + 8));
                if (o != null && o.id().equals(f.id())) heldCount++;
            }
        return VillageMath.forceReady(true, heldCount, total, t.forceDays, forceDaysRequired());
    }

    // ------------------------------------------------------------ the church (Tyler 14:45)

    /**
     * The church beat: earning, displacement (contested interval,
     * accrual paused for both sides), and the RELIGION vector —
     * which flows only to factions whose STATE FAITH holds the
     * pulpit. The church is never a culture source: its culture
     * pressure (in cultureBeat) is denominated in the holding
     * faction's government type, and an unclaimed church exerts
     * nothing and accrues nothing.
     */
    private void churchBeat(Town t) {
        if (!t.churchPresent) return;
        // Contested interval running: accrual paused; at its end the challenger is re-judged.
        if (!t.churchContestedFaith.isBlank()) {
            if (day() > t.churchContestedUntilDay) {
                var facts = churchFacts(t);
                String verdict = VillageMath.churchHolder(facts, churchPresencePct());
                if (verdict.equals(t.churchContestedFaith)) {
                    t.churchFaith = verdict;
                    NpcEvents.emit(manager.plugin(), "village_church", t.name, "-",
                            "The church at " + t.name + " was rededicated — its pulpit now serves a new faith.");
                }
                t.churchContestedFaith = ""; t.churchContestedUntilDay = -1;
            }
            return; // paused either way today
        }
        var facts = churchFacts(t);
        String verdict = VillageMath.churchHolder(facts, churchPresencePct());
        if (!verdict.equals(t.churchFaith)) {
            if (t.churchFaith.isBlank()) {
                t.churchFaith = verdict;
                NpcEvents.emit(manager.plugin(), "village_church", t.name, "-",
                        "The church at " + t.name + " has a congregation at last — its pulpit is held.");
            } else if (!verdict.isBlank()) {
                t.churchContestedFaith = verdict;
                t.churchContestedUntilDay = day() + churchContestedDays();
                NpcEvents.emit(manager.plugin(), "village_church", t.name, "-",
                        "The pulpit at " + t.name + " is CONTESTED — rededication takes time, and presence accrues for neither side.");
            } else {
                t.churchFaith = ""; // the congregation is gone; the church stands unclaimed again
            }
            return;
        }
        // Held and uncontested: RELIGION leaning accrues to state-faith factions (free villages only — a held town needs no courtship).
        if (t.village && !t.churchFaith.isBlank() && manager.faith().available()) {
            for (var f : manager.factions().allFactions()) {
                if (t.churchFaith.equals(manager.faith().stateFaithOf(f.id()))) {
                    VillageMath.accrue(t.leaning, f.id().toString(), VillageMath.Vector.RELIGION,
                            religionPerDay(), religionCap());
                }
            }
        }
    }

    private VillageMath.ChurchFacts churchFacts(Town t) {
        Map<String, Integer> adherents = new HashMap<>();
        int residents = 0;
        for (NpcRecord r : residentsOf(t)) {
            residents++;
            String faith = r.faith();
            if (faith == null || faith.isBlank()) {
                String via = manager.faith().available() ? manager.faith().faithOfNpc(r.id(), "") : "";
                faith = via == null ? "" : via;
            }
            if (!faith.isBlank()) adherents.merge(faith, 1, Integer::sum);
        }
        return new VillageMath.ChurchFacts(residents, adherents, t.churchFaith);
    }

    /** The faction whose state faith holds this town's church, if any (display + vector surfaces). */
    public String churchHolderFactionLine(Town t) {
        if (t == null || !t.churchPresent) return "";
        if (t.churchFaith.isBlank()) return "unclaimed — no faith holds its pulpit";
        String holder = t.churchFaith;
        if (manager.faith().available()) {
            for (var f : manager.factions().allFactions()) {
                if (t.churchFaith.equals(manager.faith().stateFaithOf(f.id()))) { holder += " (state faith of " + f.name() + ")"; break; }
            }
        }
        if (!t.churchContestedFaith.isBlank()) holder += " — CONTESTED until day " + t.churchContestedUntilDay;
        return holder;
    }

    // ------------------------------------------------------------ culture (Amendment 2 + correction)

    /**
     * The culture beat for village-scope towns. Pressure is
     * recomputed daily: faction towns press with their government's
     * type; free villages RELAY their copied culture to neighbouring
     * VILLAGES only, attenuated — a village exerts no pressure on
     * faction towns, and originates nothing, ever. Heritage accrues
     * under a holder and decays (toward its floor) without one.
     */
    private void cultureBeat(Town t) {
        Map<String, Double> pressure = new HashMap<>();
        // Faction towns press every village-scope town in range.
        for (var f : manager.factions().allFactions()) {
            double nearest = Double.MAX_VALUE;
            for (Town ft : towns().townsOf(f.id())) {
                if (ft.centerRef == null || ft.centerRef.isBlank() || ft.id.equals(t.id)) continue;
                nearest = Math.min(nearest, LocRef.distance(t.centerRef, ft.centerRef));
            }
            if (nearest < Double.MAX_VALUE / 2) {
                double p = VillageMath.pressureFor(nearest, proximityRange(), pressureMax());
                if (p > 0) pressure.merge(f.governmentId(), p, Double::sum);
            }
        }
        // Village relay: only INTO free villages, only what was copied, attenuated.
        if (t.village) {
            for (Town other : freeVillages()) {
                if (other.id.equals(t.id) || other.culture == null || other.culture.isBlank()) continue;
                double d = LocRef.distance(t.centerRef, other.centerRef);
                if (d >= Double.MAX_VALUE / 2) continue;
                double p = VillageMath.pressureFor(d, proximityRange(), pressureMax()) * relayFactor();
                if (p > 0) pressure.merge(other.culture, p, Double::sum);
            }
        }
        // The held church presses in the HOLDING faction's government type (Amendment 2's temple, Tyler 14:45 §6).
        if (t.churchPresent && !t.churchFaith.isBlank() && t.churchContestedFaith.isBlank() && manager.faith().available()) {
            for (var f : manager.factions().allFactions()) {
                if (t.churchFaith.equals(manager.faith().stateFaithOf(f.id())))
                    pressure.merge(f.governmentId(), pressureMax(), Double::sum);
            }
        }
        // The leaning leader bleeds a little culture.
        var totals = VillageMath.totals(t.leaning);
        String leader = VillageMath.peacefulLeader(totals, Double.MAX_VALUE / 4, 0, List.of());
        if (leader == null && !totals.isEmpty()) leader = totals.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        if (leader != null) {
            var lf = manager.factions().byId(UUID.fromString(leader));
            if (lf != null) pressure.merge(lf.governmentId(), 1.0, Double::sum);
        }
        // Heritage: accrue under a holder; decay without one.
        if (!t.holderGov.isBlank() && !t.village) {
            VillageMath.accrueHeritage(t.cultureHeritage, t.holderGov, heritagePerDay());
        } else if (t.village) {
            VillageMath.decayHeritage(t.cultureHeritage, t.cultureFloor, heritageDecay());
        }
        // Determination / flip.
        if (t.culture == null || t.culture.isBlank()) {
            String det = VillageMath.determineCulture(t.cultureHeritage, t.cultureFloor, pressure, "");
            if (!det.isBlank()) {
                t.culture = det;
                NpcEvents.emit(manager.plugin(), "village_culture", t.name, "-",
                        t.name + " has taken on the ways of " + det + " — copied, as villages do, from those who held and neighboured it.");
            }
            t.cultureChallenger = ""; t.cultureChallengeDays = 0;
            return;
        }
        // Challenger = strongest foreign pressure.
        String challenger = ""; double challengerP = 0;
        for (var e : pressure.entrySet()) {
            if (e.getKey().equals(t.culture)) continue;
            if (e.getValue() > challengerP) { challengerP = e.getValue(); challenger = e.getKey(); }
        }
        int streakBase = challenger.equals(t.cultureChallenger) ? t.cultureChallengeDays : 0;
        int streak = VillageMath.challengeStreak(t.culture, t.cultureHeritage, t.cultureFloor, pressure, flipMargin(), streakBase);
        if (streak > 0 && !challenger.isBlank()) {
            t.cultureChallenger = challenger;
            t.cultureChallengeDays = streak;
            if (streak >= flipDays()) {
                String old = t.culture;
                t.culture = challenger;
                t.cultureChallenger = ""; t.cultureChallengeDays = 0;
                NpcEvents.emit(manager.plugin(), "village_culture", t.name, "-",
                        "The ways of " + old + " are giving ground in " + t.name + " — its buildings will follow "
                                + challenger + " now. The old layer stands beneath, as archaeology.");
            }
        } else {
            t.cultureChallenger = ""; t.cultureChallengeDays = 0;
        }
    }

    /** A holding ends or changes hands: stamp the old holder's floor if the holding was long, then open the new holding. */
    public void onHolderChange(Town t, String newFactionId, String newGov) {
        if (!t.holderGov.isBlank() && t.holderSinceDay >= 0) {
            VillageMath.stampFloor(t.cultureHeritage, t.cultureFloor, t.holderGov,
                    day() - t.holderSinceDay, floorDays(), floorFraction());
        }
        t.holderFaction = newFactionId == null ? "" : newFactionId;
        t.holderGov = newGov == null ? "" : newGov;
        t.holderSinceDay = day();
    }

    // ------------------------------------------------------------ founding union (§64's original path)

    /**
     * A NEW faction is born at a free village: the village becomes
     * its capital directly — no leaning required. The capital record
     * (synthesised by the caller under the §36 invariant) receives
     * the village's stock, census, church and (blank or copied)
     * culture; the footprint is claimed on the normal rails (the
     * center claim is the caller's founding claim — free; the rest
     * price through claimForFaction exactly as any claim does);
     * the village purse and larder fold into the treasury at §50
     * prices. Villagers remain villagers.
     */
    public void applyFoundingUnion(Town capital, FactionsHook.FactionInfo f, SiteSurvey.VillageScan scan, Location capitalLoc) {
        if (capital == null || f == null || scan == null) return;
        capital.villageOrigin = true;
        capital.villageBeds = scan.beds();
        capital.villageHouses = scan.houses();
        capital.villageBedRefs = new ArrayList<>(scan.bedRefs());
        capital.villageCensus = new LinkedHashMap<>(scan.census());
        capital.churchPresent = scan.churchPresent();
        capital.discoveredDay = day();
        capital.villageStockDay = day();
        // Footprint claims beyond the founding claim, on the normal rails.
        int radius = footprintRadius();
        int cap = manager.factions().claimLimitOf(f.id());
        int ccx = capitalLoc.getBlockX() >> 4, ccz = capitalLoc.getBlockZ() >> 4;
        for (int cx = ccx - radius; cx <= ccx + radius; cx++) {
            for (int cz = ccz - radius; cz <= ccz + radius; cz++) {
                if (cx == ccx && cz == ccz) continue;
                Location at = new Location(capitalLoc.getWorld(), cx * 16 + 8, capitalLoc.getBlockY(), cz * 16 + 8);
                var owner = manager.factions().claimOwnerAt(at);
                if (owner != null && owner.id().equals(f.id())) continue;
                if (owner != null) continue; // someone else's ground is never taken by a founding
                manager.factions().claimForFaction(f.id(), at, cap > 0 ? cap : Integer.MAX_VALUE);
            }
        }
        // Purse + larder fold into the treasury (real money, §50-priced).
        long seed = VillageMath.seedFor(capitalLoc.getWorld().getName(), capitalLoc.getBlockX(), capitalLoc.getBlockZ());
        double purse = VillageMath.seedPurse(seed);
        int food = VillageMath.seedFood(seed);
        Double bread = manager.marketPrices().priceFor("BREAD");
        double fold = purse + food * (bread != null ? bread : 0.6);
        if (fold > 0) manager.factions().treasuryDeposit(f.id(), round2(fold));
        onHolderChange(capital, f.id().toString(), f.governmentId());
        registerSmithyCredit(capital);
        String villageName = VillageMath.villageName(seed, towns().allTownNames(capital));
        var entry = manager.phase9().directorFor(f.id().toString());
        NpcFactionStore.logActivity(entry, day(), "VILLAGE_FOUNDED", 0,
                f.name() + " was founded at the village of " + villageName + " (" + capitalLoc.getBlockX() + ", "
                        + capitalLoc.getBlockZ() + ") — " + scan.beds() + " beds and " + scan.houses()
                        + " houses already standing; the villagers remain villagers, and the town starts past the no-beds bottleneck.", "-", "-");
        manager.postEvent("VILLAGE_FOUNDED", f.name() + " was founded at the village of " + villageName + ".");
        manager.save();
    }

    /** The smithy's registry-level status: a standing smithy is the town's smithing industry site (planner credit lives in BuildEngine.completedCountForTown). */
    public void registerSmithyCredit(Town t) {
        if (t == null || VillageMath.censusCount(t.villageCensus, "smithy") <= 0) return;
        manager.plugin().getLogger().info("§64: " + t.name + "'s standing smithy is registered as its smithing industry site — no duplicate smithy will be queued.");
    }

    // ------------------------------------------------------------ annexation of a free village

    private int townCapOf(FactionsHook.FactionInfo f) {
        return TownMath.townCapFor(manager.tierOf(f.id()),
                cfg().getInt("towns.max-towns-hamlet", 1),
                cfg().getInt("towns.max-towns-town", 2),
                cfg().getInt("towns.max-towns-city", 3));
    }

    /** True when this faction's road into the village is CONSENT (the village agrees). Judged fresh at every call. */
    public boolean consentFor(Town t, FactionsHook.FactionInfo annexer) {
        if (t == null || annexer == null) return false;
        String leader = VillageMath.peacefulLeader(VillageMath.totals(t.leaning), threshold(), margin(), t.peaceBarred);
        return annexer.id().toString().equals(leader);
    }

    /** The exact refusal for annexing a free village, or null when a road (consent or force) is open. */
    public String villageAnnexError(Town t, FactionsHook.FactionInfo annexer) {
        if (t == null) return "No such town.";
        if (annexer == null) return "You are not in a faction.";
        if (!enabled()) return "The villages system is disabled (villages.enabled).";
        if (t.dissolved) return "That village is dissolved — there is nothing left to annex.";
        if (towns().townsOf(annexer.id()).size() >= townCapOf(annexer))
            return "Your faction is at its town cap (" + townCapOf(annexer) + ") for its capital tier.";
        if (consentFor(t, annexer)) return null;
        if (forceReadyFor(t, annexer)) return null;
        var totals = VillageMath.totals(t.leaning);
        double mine = totals.getOrDefault(annexer.id().toString(), 0.0);
        String leaderLine = "no faction leads its leaning";
        double lead = 0; String leadName = "";
        for (var e : totals.entrySet()) if (e.getValue() > lead) { lead = e.getValue(); leadName = e.getKey(); }
        if (!leadName.isBlank()) {
            var lf = manager.factions().byId(UUID.fromString(leadName));
            leaderLine = (lf != null ? lf.name() : leadName) + " leads at " + (long) lead;
        }
        String bar = t.peaceBarred.contains(annexer.id().toString())
                ? " Your faction seized this village once — the peaceful road back is closed to you; only force remains." : "";
        return t.name + " does not lean your way: you stand at " + (long) mine + " of " + (long) threshold()
                + " needed (" + leaderLine + "), and you do not hold its center and most of its ground. "
                + "Court it — gifts, food, a held church, buildings, kin — or take the ground and hold it "
                + forceDaysRequired() + " days." + bar;
    }

    /**
     * Annex a free village into a faction — the §49 transfer
     * discipline with the village's own gates. Consent: no unrest,
     * stock intact, annals record a union. Force: unrest, a SEIZURE
     * in the annals, the seizer's peaceful leaning zeroed and the
     * peaceful road barred to them, and the church (if the seizer
     * holds a state faith) enters forced rededication per §F4's
     * trophy practice. Either way the village keeps its stock,
     * census, church and copied culture; its purse and larder fold
     * into the treasury at §50 prices; the mayor seat falls vacant.
     */
    public String annexVillage(Town t, FactionsHook.FactionInfo annexer, String actorName) {
        String err = villageAnnexError(t, annexer);
        if (err != null) return err;
        boolean consent = consentFor(t, annexer);
        String annexerId = annexer.id().toString();
        // Purse + larder fold in (real money at §50 prices) before the record changes hands.
        Double bread = manager.marketPrices().priceFor("BREAD");
        double fold = t.villagePurse + t.villageFood * (bread != null ? bread : 0.6);
        if (fold > 0) manager.factions().treasuryDeposit(annexer.id(), round2(fold));
        t.villagePurse = 0; t.villageFood = 0;
        // The transfer itself.
        t.factionId = annexerId;
        t.village = false;
        t.capital = false;
        t.mayorKind = "NONE"; t.mayorId = ""; t.mayorName = "";
        t.vacantSinceDay = day();
        t.electionOpen = false; t.votes.clear(); t.candidates.clear();
        // Its store travels under the recomputed key: plot at the bell (the civic anchor).
        Map<String, String> store = towns().storeFor(t);
        store.put("plot", t.centerRef);
        store.put("owner", TownManager.storeKey(t));
        onHolderChange(t, annexerId, annexer.governmentId());
        registerSmithyCredit(t);
        var entry = manager.phase9().directorFor(annexerId);
        if (consent) {
            NpcFactionStore.logActivity(entry, day(), "VILLAGE_UNION", 0,
                    actorName + " brought " + t.name + " into " + annexer.name() + " by CONSENT — the village leaned their way ("
                            + (long) VillageMath.total(t.leaning, annexerId) + " leaning), its stock, church and ways came with it; the mayor seat is vacant.", "-", "-");
            manager.postEvent("VILLAGE_UNION", annexer.name() + " and the free village of " + t.name
                    + " are one — the village agreed, and its name, stock and church came with it.");
        } else {
            t.unrestUntilDay = day() + unrestDays();
            if (!t.peaceBarred.contains(annexerId)) t.peaceBarred.add(annexerId);
            VillageMath.zeroPeaceful(t.leaning, annexerId);
            // §F4 trophy practice: a seizer with a state faith rededicates the church by force (contested interval, costs stand).
            if (t.churchPresent && manager.faith().available()) {
                String sf = manager.faith().stateFaithOf(annexer.id());
                if (sf != null && !sf.isBlank() && !sf.equals(t.churchFaith)) {
                    t.churchContestedFaith = sf;
                    t.churchContestedUntilDay = day() + churchContestedDays();
                }
            }
            NpcFactionStore.logActivity(entry, day(), "VILLAGE_SEIZED", 0,
                    actorName + " SEIZED " + t.name + " for " + annexer.name() + " — the ground was held, the village did not agree. Unrest until day "
                            + t.unrestUntilDay + "; the annals record a seizure, and the peaceful road back is closed to "
                            + annexer.name() + ".", "-", "-");
            manager.postEvent("VILLAGE_SEIZED", annexer.name() + " seized the free village of " + t.name
                    + " — the annals record a SEIZURE, and the village is in unrest.");
        }
        manager.save();
        return null;
    }

    // ------------------------------------------------------------ the Director courts and takes

    /**
     * The Director's village evaluation for ONE faction — called
     * ONLY from decision passes, beside §49's directorAnnexPass
     * (which skips villages). Same permission law (AnnexMath):
     * pure-NPC factions act autonomously (one annexation per pass);
     * any human member means proposals only, never execution.
     */
    public void directorVillagePass(FactionsHook.FactionInfo f) {
        if (!enabled() || !manager.factions().available()) return;
        if (!towns().capitalAiEnabled(f.id())) return;
        var permission = AnnexMath.permission(true, towns().hasHumanMember(f));
        if (permission == AnnexMath.Permission.NONE) return;
        for (Town t : freeVillages()) {
            if (villageAnnexError(t, f) != null) continue;
            if (permission == AnnexMath.Permission.AUTONOMOUS) {
                if (annexVillage(t, f, "the Director") == null) return; // one per pass
            } else {
                proposeVillageAnnexation(f, t);
            }
        }
    }

    /** File a village annex proposal (mirrors §49's proposeAnnexation; the victim is a free village, not a faction). */
    private void proposeVillageAnnexation(FactionsHook.FactionInfo f, Town t) {
        boolean consent = consentFor(t, f);
        String how = consent ? "the village leans your way" : "your faction holds its ground";
        if (manager.phase9().isNpcFaction(f.id().toString())) {
            var entry = manager.phase9().npcFaction(f.id().toString());
            if (entry == null) return;
            String detail = "Annex the free village of " + t.name + " (" + how + ")?";
            for (String pr : entry.proposals) if (pr.contains("|ANNEX|") && pr.contains(detail)) return;
            entry.proposals.add(day() + "|director|ANNEX|" + detail
                    + " The faction has human members — the Director does not annex alone; the leader may /town annex it.");
            while (entry.proposals.size() > 50) entry.proposals.remove(0);
            NpcFactionStore.logFaction(entry, day(), "The Director proposes annexing the free village of " + t.name
                    + " — " + how + "; the faction has human members, so it does not annex alone.");
            manager.save();
            return;
        }
        var entry = manager.phase9().directorIfPresent(f.id().toString());
        if (entry == null) return;
        if (!towns().fileAnnexProposal(entry, t)) return;
        NpcFactionStore.logActivity(entry, day(), "ANNEX_PROPOSAL", 0,
                "The Director proposes annexing the free village of " + t.name + " — " + how
                        + ". Approve with /npc director approveannex; it never executes on its own.", "-", "-");
        manager.save();
    }

    // ------------------------------------------------------------ player gift rails (real flows)

    /** MONEY vector: a treasury gift into the village purse. Leader-only, like annexation. Real money moves or nothing does. */
    public String giveMoney(Player p, Town village, double amount) {
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are not in a faction.";
        if (!towns().isLeader(f, p.getUniqueId())) return "Only the faction leader gives from the treasury.";
        if (amount <= 0) return "A gift must be worth something.";
        if (!manager.factions().treasuryWithdraw(f.id(), amount))
            return "The treasury cannot cover a gift of " + (long) amount + ".";
        village.villagePurse = round2(village.villagePurse + amount);
        double appraisal = VillageMath.stockAppraisal(village.villageBeds, village.villageHouses, bedValue(), houseValue());
        double pts = VillageMath.moneyPoints(amount, appraisal, buyoutMultiple(), threshold());
        VillageMath.accrue(village.leaning, f.id().toString(), VillageMath.Vector.MONEY, pts, threshold());
        var entry = manager.phase9().directorFor(f.id().toString());
        NpcFactionStore.logActivity(entry, day(), "VILLAGE_GIFT", amount,
                p.getName() + " gifted " + (long) amount + " to the free village of " + village.name
                        + " — its leaning toward " + f.name() + " grows (" + (long) VillageMath.total(village.leaning, f.id().toString())
                        + " of " + (long) threshold() + ").", "-", "-");
        manager.save();
        return null;
    }

    /** FOOD vector: food carried from the player's own hand into the village food store. Real items move or nothing does. */
    public String giveFood(Player p, Town village, int units) {
        var f = manager.factions().available() ? manager.factions().factionOf(p.getUniqueId()) : null;
        if (f == null) return "You are not in a faction.";
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == org.bukkit.Material.AIR || !hand.getType().isEdible())
            return "Hold food in your main hand — the village takes what you carry, nothing conjured.";
        int take = Math.min(Math.max(1, units), hand.getAmount());
        hand.setAmount(hand.getAmount() - take);
        village.villageFood += take;
        double pts = take * foodPtsPerUnit() * VillageMath.needsModifier(village.villageCensus, VillageMath.Vector.FOOD, needsModifier());
        VillageMath.accrue(village.leaning, f.id().toString(), VillageMath.Vector.FOOD, pts, foodCapPts());
        var entry = manager.phase9().directorFor(f.id().toString());
        NpcFactionStore.logActivity(entry, day(), "VILLAGE_GIFT", 0,
                p.getName() + " carried " + take + " food to the free village of " + village.name
                        + " — gratitude is real but fades; sustained feeding is what holds it.", "-", "-");
        manager.save();
        return null;
    }

    /** The leaning display lines (shared by /town annex, /town village and any GUI parity surface). */
    public List<String> leaningLines(Town t, FactionsHook.FactionInfo viewer) {
        List<String> out = new ArrayList<>();
        var totals = VillageMath.totals(t.leaning);
        if (totals.isEmpty()) { out.add("No faction has any leaning here yet."); return out; }
        List<Map.Entry<String, Double>> sorted = new ArrayList<>(totals.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        for (var e : sorted) {
            var f = manager.factions().byId(UUID.fromString(e.getKey()));
            String name = f != null ? f.name() : e.getKey();
            StringBuilder sb = new StringBuilder(name + ": " + (long) (double) e.getValue() + " total");
            List<String> parts = new ArrayList<>();
            for (VillageMath.Vector v : VillageMath.Vector.values()) {
                double pts = VillageMath.points(t.leaning, e.getKey(), v);
                if (pts > 0) parts.add(v.name().toLowerCase() + " " + (long) pts);
            }
            if (!parts.isEmpty()) sb.append(" (").append(String.join(", ", parts)).append(")");
            if (viewer != null && e.getKey().equals(viewer.id().toString())) sb.append(" — yours");
            out.add(sb.toString());
        }
        out.add("Peaceful annexation needs " + (long) threshold() + " and a clear lead of " + (long) margin() + ".");
        return out;
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
