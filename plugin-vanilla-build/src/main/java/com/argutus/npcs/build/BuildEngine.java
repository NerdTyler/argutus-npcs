package com.argutus.npcs.build;

import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.CoreHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.BedMath;
import com.argutus.npcs.logic.BuildMaterials;
import com.argutus.npcs.logic.BuildMath;
import com.argutus.npcs.logic.DeliveryMath;
import com.argutus.npcs.logic.MaintenanceMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.logic.ShipMath;
import com.argutus.npcs.logic.TransportMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.logic.RoadPlanner;
import com.argutus.npcs.logic.Templates;
import com.argutus.npcs.logic.TerraformMath;
import com.argutus.npcs.logic.TownPlanner;
import com.argutus.npcs.store.TownStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.TileState;
import org.bukkit.block.data.type.Bed;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

/**
 * Town building + roads runtime (SPEC §19/§20). Projects come from the
 * pure TownPlanner queue; this engine executes them block by block from
 * REAL materials in the faction material chest. Placement is
 * conservative: only into air or vegetation, never replacing any
 * existing block — so player builds are untouchable.
 *
 * §35 (1.4.3) closes the old §19.4 named gap: ArgutusCore's
 * placed-block tracker IS reachable now (hook/CoreHook), and project
 * starts run SitePrep — trees in the plot may be felled and terrain
 * levelled SLIGHTLY toward the plot grade, inside the faction's own
 * claims only, under TerraformMath's three-layer protection
 * (registry + seed-diff + tree rule). Placement itself is unchanged.
 */
public final class BuildEngine {
    private static final Set<Material> REPLACEABLE = Set.of(Material.AIR, Material.CAVE_AIR, Material.SHORT_GRASS,
            Material.TALL_GRASS, Material.FERN, Material.LARGE_FERN, Material.SNOW, Material.DEAD_BUSH,
            Material.DANDELION, Material.POPPY, Material.OXEYE_DAISY, Material.AZURE_BLUET);

    private final JavaPlugin plugin;
    private final TownStore town;
    private final FactionsHook factions;
    private final CompaniesHook companies;
    private final CoreHook core;
    private final SitePrep sitePrep;
    // §68 (1.5.34, §68.4): the seat is QUEUE_INSTITUTION-class — under a
    // short runway the Director does not START one. The engine cannot see
    // treasuries, so NpcManager installs this per-faction verdict (the
    // terraformToggle precedent); null = no gate (player-ordered starts
    // and approve paths are never runway-gated).
    private java.util.function.Predicate<UUID> seatRunwayBlocked;
    public void setSeatRunwayGate(java.util.function.Predicate<UUID> gate) { this.seatRunwayBlocked = gate; }
    private final Map<String, Long> nextPlaceAt = new HashMap<>();
    // §60 (1.5.19): per-project round-robin scan cursors for maintenance detection (transient perf state, like nextPlaceAt).
    private final Map<String, Integer> maintenanceCursors = new HashMap<>();
    private static final Set<String> REPLACEABLE_NAMES = REPLACEABLE.stream().map(Material::name)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    public BuildEngine(JavaPlugin plugin, TownStore town, FactionsHook factions, CompaniesHook companies,
                       CoreHook core, java.util.function.Function<UUID, Boolean> terraformToggle) {
        this.plugin = plugin;
        this.town = town;
        this.factions = factions;
        this.companies = companies;
        this.core = core;
        this.sitePrep = new SitePrep(plugin, town, factions, core, terraformToggle);
    }

    public static Location parseLoc(String ref) {
        String[] p = LocRef.decode(ref);
        if (p == null) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        return new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
    }

    public static String locRef(Location l) {
        return LocRef.encode(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    public Map<String, String> storeForFaction(UUID factionId) {
        return town.storeFor("FACTION:" + factionId);
    }

    /**
     * §36: the store a PROJECT draws from. Projects started for a
     * town carry a "store-key" (the town's store key); everything
     * else falls back to the faction (capital) store — pre-1.5.0
     * behaviour, byte for byte.
     */
    public Map<String, String> storeForProject(Map<String, Object> p, UUID factionId) {
        Object key = p.get("store-key");
        if (key != null && !String.valueOf(key).isBlank()) return town.storeFor(String.valueOf(key));
        return storeForFaction(factionId);
    }

    /** §36: the active project stamped for one town, if any. */
    public Map<String, Object> activeProjectForTown(String townId) {
        for (Map<String, Object> p : town.projects) {
            if (townId.equals(String.valueOf(p.get("town-id"))) && "ACTIVE".equals(p.get("state"))) return p;
        }
        return null;
    }

    /** §36: completed-template count within one town's own build history. */
    public int completedCountForTown(String townId, String template) {
        int n = 0;
        for (Map<String, Object> p : town.projects) {
            if (townId.equals(String.valueOf(p.get("town-id")))
                    && template.equals(p.get("template")) && "COMPLETE".equals(p.get("state"))) n++;
        }
        // §64 (1.5.22) census credit: a village-origin town's STANDING vanilla
        // buildings satisfy planning exactly as if built — a census smithy
        // counts as a standing SMITHY, a census library as a standing LIBRARY
        // (functional roles, NOT §52 units: no block map, no appraisal).
        if (townId != null && !townId.isBlank() && ("SMITHY".equals(template) || "LIBRARY".equals(template) || "TAVERN".equals(template))) {
            for (var t : town.towns) {
                if (!t.id.equals(townId)) continue;
                if (t.villageOrigin) {
                    if ("SMITHY".equals(template) && t.villageCensus.getOrDefault("smithy", 0) >= 1) n++;
                    if ("LIBRARY".equals(template) && t.villageCensus.getOrDefault("library", 0) >= 1) n++;
                    // §66 (1.5.24): the census tavern credits the Director exactly like
                    // the smithy — a village that already keeps a tavern never gets a
                    // duplicate queued (Tyler 2026-11-29 15:36).
                    if ("TAVERN".equals(template) && t.villageCensus.getOrDefault("tavern", 0) >= 1) n++;
                }
                break;
            }
        }
        return n;
    }

    // ---------- §64 (1.5.22): per-town style resolution ----------

    /** The town record a project belongs to (townId, else the faction's capital record). */
    private com.argutus.npcs.model.Town townFor(FactionsHook.FactionInfo f, String townId) {
        if (townId != null && !townId.isBlank()) {
            for (var t : town.towns) if (t.id.equals(townId)) return t;
            return null;
        }
        for (var t : town.towns) if (t.id.equals(f.id().toString())) return t;
        return null;
    }

    /** How a project in this town resolves its §19 style (culture / vernacular / commissioner). */
    public com.argutus.npcs.logic.VillageMath.StyleResolution styleResolutionFor(
            FactionsHook.FactionInfo f, String townId, Location origin) {
        var t = townFor(f, townId);
        boolean scope = t != null && (t.village || t.villageOrigin);
        String culture = t == null ? "" : t.culture;
        String biome = "";
        Location at = origin;
        if (at == null && t != null) at = parseLoc(t.centerRef);
        if (at != null && at.getWorld() != null) {
            try { biome = at.getWorld().getBiome(at).name(); } catch (Throwable ignored) { biome = ""; }
        }
        return com.argutus.npcs.logic.VillageMath.resolveStyle(scope, culture, f.governmentId(), biome);
    }

    /** The government whose §19 row + bill a town's queue prices in (culture where copied). */
    public String queueGovFor(FactionsHook.FactionInfo f, String townId) {
        var r = styleResolutionFor(f, townId, null);
        return r.kind() == com.argutus.npcs.logic.VillageMath.StyleKind.CULTURE ? r.governmentId() : f.governmentId();
    }

    /**
     * §64 vernacular bills: in a culturally blank village town, rewrite a
     * queue's PRIMARY counts to the biome palette primary, so the shortfall
     * contracts ask for what the palette-substituted build actually consumes.
     */
    public void vernacularizeQueue(FactionsHook.FactionInfo f, String townId, List<TownPlanner.Project> queue) {
        var r = styleResolutionFor(f, townId, null);
        if (r.kind() != com.argutus.npcs.logic.VillageMath.StyleKind.VERNACULAR) return;
        String palPrimary = r.palettePrimary();
        for (TownPlanner.Project pr : queue) {
            movePrimary(pr.bill(), palPrimary);
            movePrimary(pr.shortfall(), palPrimary);
        }
    }

    private static void movePrimary(Map<String, Integer> m, String palPrimary) {
        Integer prim = m.remove("PRIMARY");
        if (prim != null && prim > 0) m.merge(palPrimary, prim, Integer::sum);
    }

    /** §68 (1.5.34, S7): the surface name of a template — RULERS_SEAT renders as its derived seat name; every other template keeps the shipped underscore-spaced form. */
    public static String displayName(String template, String governmentId) {
        if ("RULERS_SEAT".equals(template)) return com.argutus.npcs.logic.SeatNames.seatName(governmentId);
        return String.valueOf(template).replace('_', ' ');
    }

    /** §64: the exact bill of a STARTED project — a vernacular project bills its palette primary. */
    public static Map<String, Integer> billForProject(Map<String, Object> p, String template) {
        String gov = String.valueOf(p.getOrDefault("gov", ""));
        Map<String, Integer> bill = new LinkedHashMap<>(BuildMaterials.bill(template, gov));
        String vern = String.valueOf(p.getOrDefault("vernacular", ""));
        if (!vern.isBlank()) {
            String[] parts = vern.split("\\|");
            if (parts.length >= 1 && !parts[0].isBlank()) movePrimary(bill, parts[0]);
        }
        return bill;
    }

    public static Inventory chestInventoryAt(String ref) {
        Location l = parseLoc(ref);
        if (l == null) return null;
        Block b = l.getBlock();
        if (b.getState() instanceof Chest chest) return chest.getInventory();
        return null;
    }

    public static Map<String, Integer> chestTotals(Inventory inv) {
        Map<String, Integer> totals = new HashMap<>();
        if (inv == null) return totals;
        for (ItemStack it : inv.getContents()) {
            if (it != null) totals.merge(it.getType().name(), it.getAmount(), Integer::sum);
        }
        return totals;
    }

    public static boolean consume(Inventory inv, Material mat, int qty) {
        if (inv == null) return false;
        int have = 0;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType() == mat) have += it.getAmount();
        if (have < qty) return false;
        int left = qty;
        for (int i = 0; i < inv.getSize() && left > 0; i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType() != mat) continue;
            int take = Math.min(left, it.getAmount());
            it.setAmount(it.getAmount() - take);
            if (it.getAmount() <= 0) inv.setItem(i, null);
            left -= take;
        }
        return true;
    }

    public Map<String, Object> activeProject(UUID factionId) {
        for (Map<String, Object> p : town.projects) {
            if (String.valueOf(p.get("faction-id")).equals(factionId.toString())
                    && "ACTIVE".equals(p.get("state"))) return p;
        }
        return null;
    }

    public int completedCount(UUID factionId, String template) {
        int n = 0;
        for (Map<String, Object> p : town.projects) {
            if (String.valueOf(p.get("faction-id")).equals(factionId.toString())
                    && template.equals(p.get("template")) && "COMPLETE".equals(p.get("state"))) n++;
        }
        return n;
    }

    /**
     * Auto-start the next planner project when tier + plot + a builder/member presence allow.
     * §62 (1.5.20): tier NONE no longer returns early — the queue itself decides:
     * threaded with the faction's citizen count + housed count, the planner's
     * founding bootstrap offers CITIZEN_HOUSE projects while citizens remain
     * unhoused (and nothing else), so a founding capital can raise its first
     * houses on its own. An empty queue (all housed, or no citizens) returns here.
     */
    public void checkAutoStart(FactionsHook.FactionInfo f, PopulationTiers.Tier tier, Set<String> industries,
                               int citizens, int housedCitizens) {
        if (f == null || tier == null) return;
        if (activeProject(f.id()) != null) return;
        Map<String, String> store = storeForFaction(f.id());
        String plotRef = store.getOrDefault("plot", "");
        boolean anarchist = "anarchist".equalsIgnoreCase(f.governmentId());
        if (!anarchist && !LocRef.valid(plotRef)) return; // leadership must mark a plot first
        List<TownPlanner.Project> queue;
        if (anarchist) {
            // No planner: citizens self-build huts near the faction home (SPEC §19.2).
            if (!f.hasHome()) return;
            Map<String, Integer> bill = BuildMaterials.bill("CITIZEN_HOUSE", "anarchist");
            queue = List.of(new TownPlanner.Project("HUT", bill, Map.of(), BuildMaterials.totalBlocks(bill)));
            if (completedCount(f.id(), "HUT") >= tier.ordinal() * 2) return;
        } else {
            Inventory inv = chestInventoryAt(store.getOrDefault("material", ""));
            queue = TownPlanner.buildQueue(tier, queueGovFor(f, null), f.doctrineId(), industries, chestTotals(inv),
                    citizens, housedCitizens);
            vernacularizeQueue(f, null, queue); // §64: blank-village capitals bill in palette
            // subtract already-completed templates (multiset)
            List<TownPlanner.Project> remaining = new ArrayList<>();
            Map<String, Integer> doneCounts = new HashMap<>();
            for (TownPlanner.Project p : queue) {
                int done = doneCounts.computeIfAbsent(p.template(), t -> completedCount(f.id(), t));
                if (done > 0) { doneCounts.put(p.template(), done - 1); continue; }
                remaining.add(p);
            }
            if (remaining.isEmpty()) return;
            fundedFirst(remaining, "", f.id().toString()); // §52: escrow-funded projects start first (capital: townId "")
            queue = remaining.subList(0, 1);
        }
        TownPlanner.Project next = queue.get(0);
        // §68 (1.5.34, §68.4): a queued seat waits out a short runway — the
        // pause binds Director STARTS only (an active seat always finishes).
        // §69 (1.5.34): the HOTEL is the same QUEUE_INSTITUTION class — a
        // queued hotel waits out a short runway on the same gate.
        if (("RULERS_SEAT".equals(next.template()) || "HOTEL".equals(next.template()))
                && seatRunwayBlocked != null && seatRunwayBlocked.test(f.id())) return;
        Location origin;
        if (anarchist) {
            World w = Bukkit.getWorld(f.homeWorld());
            if (w == null) return;
            int ox = (int) f.homeX() + 6 + completedCount(f.id(), "HUT") * 7;
            int oz = (int) f.homeZ() + 4;
            origin = new Location(w, ox, w.getHighestBlockYAt(ox, oz), oz);
        } else {
            Location plot = parseLoc(plotRef);
            if (plot == null) return;
            int idx = 0;
            for (Map<String, Object> p : town.projects) if (String.valueOf(p.get("faction-id")).equals(f.id().toString())) idx++;
            int ox = plot.getBlockX() + (idx % 4) * 11;
            int oz = plot.getBlockZ() + (idx / 4) * 11;
            origin = new Location(plot.getWorld(), ox, plot.getWorld().getHighestBlockYAt(ox, oz), oz);
        }
        startProject(f, next.template(), origin, store.getOrDefault("cancelMode", "stay"));
    }

    /**
     * §36: the town-scoped twin of {@link #checkAutoStart} — same
     * planner queue, but the plot/materials/completion history come
     * from the TOWN store (storeKey) and the TOWN's own projects
     * (townId). The anarchist self-build branch stays capital-only
     * (anarchist towns are Director-only bookkeeping, §36.2 NONE).
     */
    public void checkAutoStartScoped(FactionsHook.FactionInfo f, PopulationTiers.Tier tier, Set<String> industries,
                                     String storeKey, String townId) {
        checkAutoStartScoped(f, tier, industries, storeKey, townId, 0, 0);
    }

    /**
     * §62 (1.5.20): the population-aware scoped start — same law as the
     * faction path. At the town's NONE tier the planner's founding
     * bootstrap (citizen/housed counts threaded from the town) offers
     * houses while the town's citizens remain unhoused; the unthreaded
     * form above keeps the pre-§62 behaviour (no counts ⇒ no bootstrap).
     */
    public void checkAutoStartScoped(FactionsHook.FactionInfo f, PopulationTiers.Tier tier, Set<String> industries,
                                     String storeKey, String townId, int citizens, int housedCitizens) {
        if (f == null || tier == null || storeKey == null || townId == null) return;
        if (activeProjectForTown(townId) != null) return;
        if ("anarchist".equalsIgnoreCase(f.governmentId())) return;
        Map<String, String> store = town.storeFor(storeKey);
        String plotRef = store.getOrDefault("plot", "");
        if (!LocRef.valid(plotRef)) return;
        Inventory inv = chestInventoryAt(store.getOrDefault("material", ""));
        List<TownPlanner.Project> queue = TownPlanner.buildQueue(tier, queueGovFor(f, townId), f.doctrineId(), industries, chestTotals(inv),
                citizens, housedCitizens);
        vernacularizeQueue(f, townId, queue); // §64: blank-village towns bill in palette
        List<TownPlanner.Project> remaining = new ArrayList<>();
        Map<String, Integer> doneCounts = new HashMap<>();
        for (TownPlanner.Project p : queue) {
            int done = doneCounts.computeIfAbsent(p.template(), t -> completedCountForTown(townId, t));
            if (done > 0) { doneCounts.put(p.template(), done - 1); continue; }
            remaining.add(p);
        }
        if (remaining.isEmpty()) return;
        fundedFirst(remaining, townId, f.id().toString()); // §52: escrow-funded projects start first
        TownPlanner.Project next = remaining.get(0);
        // §68 (1.5.34, §68.4): a queued seat waits out a short runway (Director starts only).
        // §69 (1.5.34): the hotel shares the QUEUE_INSTITUTION runway class and this gate.
        if (("RULERS_SEAT".equals(next.template()) || "HOTEL".equals(next.template()))
                && seatRunwayBlocked != null && seatRunwayBlocked.test(f.id())) return;
        Location plot = parseLoc(plotRef);
        if (plot == null) return;
        int idx = 0;
        for (Map<String, Object> p : town.projects) if (townId.equals(String.valueOf(p.get("town-id")))) idx++;
        int ox = plot.getBlockX() + (idx % 4) * 11;
        int oz = plot.getBlockZ() + (idx / 4) * 11;
        Location origin = new Location(plot.getWorld(), ox, plot.getWorld().getHighestBlockYAt(ox, oz), oz);
        startProject(f, next.template(), origin, store.getOrDefault("cancelMode", "stay"), storeKey, townId);
    }

    /**
     * §52 (1.5.15) queue priority: projects with player escrow behind them are selected
     * before unfunded ones — an ORDERING WRAPPER over the planner's queue (its logic is
     * untouched; the sort is stable, so equal coverage keeps the planner's order).
     * Coverage = escrow balance over the flat-priced bill, one consistent basis per sort.
     */
    private void fundedFirst(List<TownPlanner.Project> queue, String townId, String factionId) {
        if (town.propertyEscrows.isEmpty() || queue.size() < 2) return;
        queue.sort(java.util.Comparator.comparingDouble((TownPlanner.Project p) -> {
            var e = com.argutus.npcs.store.PropertyData.escrowFor(town.propertyEscrows, townId, p.template(), factionId, false);
            if (e == null) return 0;
            double target = 0;
            for (var en : p.bill().entrySet()) target += Math.max(0, en.getValue()) * 2.0;
            return target <= 0 ? 0 : com.argutus.npcs.store.PropertyData.escrowBalance(e) / target;
        }).reversed());
    }

    public Map<String, Object> startProject(FactionsHook.FactionInfo f, String template, Location origin, String cancelMode) {
        return startProject(f, template, origin, cancelMode, null, null);
    }

    /**
     * §36: town-scoped project start — the project is stamped with
     * the town's store key + town id, so stepping draws materials
     * from the TOWN material chest and the town's own build history
     * counts it. Null storeKey/townId = the capital behaviour above.
     */
    /**
     * §68 (1.5.34, S1b): the one-seat-per-town verdict over this store's
     * project records — the pure SeatMath.seatStanding rule with the
     * town resolved here: the town by id, or (townId null) the given
     * faction's capital town. An unstamped (designated) seat counts
     * only against its OWN faction's capital (audit fix: the shipped
     * scope counted it against every capital). Public: the player
     * designate path checks the same guard for the designating
     * faction's own capital.
     */
    public boolean seatStanding(String townId, String factionId) {
        com.argutus.npcs.model.Town t = townId != null ? town.townById(townId)
                : factionId != null ? town.capitalOf(factionId) : null;
        String effTownId = t != null ? t.id : townId;
        String effFactionId = t != null ? t.factionId : factionId;
        boolean capital = t != null ? t.capital : townId == null;
        return com.argutus.npcs.logic.SeatMath.seatStanding(town.projects, effTownId, effFactionId, capital);
    }

    public Map<String, Object> startProject(FactionsHook.FactionInfo f, String template, Location origin, String cancelMode,
                                            String storeKey, String townId) {
        // §68 (1.5.34, S1b): HARD GUARD — one ruler's seat per town. Refuses
        // (null, like the blank-village landmark refusal below) when the
        // town already holds a completed or ACTIVE seat, on every start
        // path that flows through here (Director auto-start, approved
        // plans, /town startproject, transport panel builds).
        if ("RULERS_SEAT".equals(template) && seatStanding(townId, f == null ? null : f.id().toString())) return null;
        // §64 (1.5.22): PER-TOWN style resolution. A village-scope town builds
        // in its copied culture's §19 row; a culturally blank village builds in
        // vanilla vernacular (biome palette over the template geometry, NO
        // signature landmark — landmarks are cultural statements); ordinary
        // towns resolve to the commissioning faction's own row, unchanged.
        var resolution = styleResolutionFor(f, townId, origin);
        String buildGov = resolution.kind() == com.argutus.npcs.logic.VillageMath.StyleKind.CULTURE
                ? resolution.governmentId() : f.governmentId();
        var style = BuildMaterials.styleFor(buildGov);
        if (resolution.kind() == com.argutus.npcs.logic.VillageMath.StyleKind.VERNACULAR
                && !resolution.landmarkAllowed() && template.equals(style.signatureTemplate())) {
            return null; // a blank village has no landmark to build
        }
        List<String> layout = Templates.layout(template, buildGov);
        String vernacularStamp = "";
        if (resolution.kind() == com.argutus.npcs.logic.VillageMath.StyleKind.VERNACULAR) {
            String[] pal = { resolution.palettePrimary(), resolution.paletteSecondary() };
            List<String> sub = new ArrayList<>(layout.size());
            for (String e : layout) {
                int cut = e.lastIndexOf(',');
                if (cut < 0) { sub.add(e); continue; }
                sub.add(e.substring(0, cut + 1) + com.argutus.npcs.logic.VillageMath.substitutePalette(
                        e.substring(cut + 1), style.primaryMaterial(), pal[0], pal[1]));
            }
            layout = sub;
            vernacularStamp = pal[0] + "|" + pal[1];
        }
        // §35 site prep: fell trees in the footprint + level slightly
        // toward the natural grade; when prep runs, the project origin
        // is re-anchored to that grade (the passed origin's Y can be a
        // tree-trunk heightmap). When prep is inactive, nothing changes.
        Location effectiveOrigin = origin;
        int grade = sitePrep.prepareBuilding(f, template, origin, storeKey);
        if (grade != Integer.MIN_VALUE && origin != null && origin.getWorld() != null) {
            effectiveOrigin = new Location(origin.getWorld(), origin.getBlockX(), grade, origin.getBlockZ());
        }
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", UUID.randomUUID().toString());
        p.put("kind", "BUILDING");
        p.put("faction-id", f.id().toString());
        p.put("faction-name", f.name());
        p.put("template", template);
        p.put("gov", buildGov);
        if (!vernacularStamp.isBlank()) p.put("vernacular", vernacularStamp);
        p.put("origin", locRef(effectiveOrigin));
        p.put("blocks", String.join(" ", layout));
        p.put("placed", 0);
        p.put("state", "ACTIVE");
        p.put("cancelMode", cancelMode == null ? "stay" : cancelMode);
        p.put("contractPostedFor", "");
        p.put("createdAt", System.currentTimeMillis());
        if (storeKey != null) p.put("store-key", storeKey);
        if (townId != null) p.put("town-id", townId);
        town.projects.add(p);
        // §68 (1.5.34, S7): the seat is named by its DERIVED name on every
        // surface — a town begins building "the Governor's Residence",
        // never a "RULERS_SEAT".
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began building " + displayName(template, buildGov)
                + " (" + layout.size() + " blocks, " + f.governmentId() + " style)");
        plugin.getLogger().info("Build project started: " + template + " for " + f.name() + " at " + locRef(effectiveOrigin));
        return p;
    }

    /** Build a road project from A to B (surface-following, L-path). Returns the project or null. */
    public Map<String, Object> startRoad(FactionsHook.FactionInfo f, Location a, Location b) {
        if (a == null || b == null || !a.getWorld().equals(b.getWorld())) return null;
        BuildMaterials.Style style = BuildMaterials.styleFor(f.governmentId());
        World w = a.getWorld();
        int width = Math.max(1, style.roadWidth());
        // Pass 1: the corridor columns in emission order (deduplicated,
        // same walk + safety cap as the original single-pass planner).
        List<int[]> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int x = a.getBlockX(), z = a.getBlockZ();
        while (x != b.getBlockX() || z != b.getBlockZ()) {
            for (int o = 0; o < width; o++) {
                int px = x, pz = z + o;
                if (seen.add(px + "," + pz)) columns.add(new int[]{px, pz});
            }
            if (x != b.getBlockX()) x += Integer.signum(b.getBlockX() - x);
            else z += Integer.signum(b.getBlockZ() - z);
            if (columns.size() > 4000) break; // safety cap
        }
        // §35 site prep: fell trees in the corridor + level slightly
        // along a clamped grade line. Null = prep inactive, and the
        // entries below are then exactly the pre-§35 surface-following
        // ones.
        int[] grades = sitePrep.prepareRoad(f, w, columns);
        List<String> blocks = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            int px = columns.get(i)[0], pz = columns.get(i)[1];
            int y = grades != null ? grades[i] : w.getHighestBlockYAt(px, pz);
            blocks.add(px + "," + y + "," + pz + "," + style.roadMaterial());
        }
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", UUID.randomUUID().toString());
        p.put("kind", "ROAD");
        p.put("faction-id", f.id().toString());
        p.put("faction-name", f.name());
        p.put("template", "ROAD");
        p.put("gov", f.governmentId());
        p.put("origin", locRef(a));
        p.put("blocks", String.join(" ", blocks));
        p.put("placed", 0);
        p.put("state", "ACTIVE");
        p.put("cancelMode", "stay");
        p.put("contractPostedFor", "");
        p.put("createdAt", System.currentTimeMillis());
        town.projects.add(p);
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began a road (" + blocks.size() + " blocks, " + style.roadMaterial() + ")");
        return p;
    }

    /** One engine step for one project: place at most one block if the rate gate allows. Returns true if it placed. */
    public boolean stepProject(Map<String, Object> p, boolean builderPresent, double rateMult) {
        if (!"ACTIVE".equals(p.get("state"))) return false;
        long now = System.currentTimeMillis();
        String id = String.valueOf(p.get("id"));
        int perHour = plugin.getConfig().getInt("building.blocks-per-hour", 120);
        long intervalMs = Math.max(500L, (long) (3_600_000.0 / Math.max(1, perHour * Math.max(0.1, rateMult))));
        if (now < nextPlaceAt.getOrDefault(id, 0L)) return false;
        if (!builderPresent) return false;
        String[] blocks = String.valueOf(p.get("blocks")).split(" ");
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null) { p.put("state", "CANCELLED"); return false; }
        int placedNow = stepWork(p, blocks, origin, 1);
        if (placedNow > 0) nextPlaceAt.put(id, now + intervalMs);
        return placedNow > 0;
    }

    /**
     * §37 (1.5.2): the remote build step — the daily away-work pass
     * advancing an ACTIVE project whose builders nobody watched.
     * Same placement core as the live step (real stock drawn from
     * the project's own store via storeForProject; §70: stock-outs
     * and obstructions PEND on the construction bill, never halt),
     * but WITHOUT the presence and rate gates: the budget is the
     * gate. Places at most maxBlocks blocks and returns how many
     * were placed. An unparseable origin (world gone) skips
     * silently — the project simply waits for the next cycle.
     */
    public int remoteStepProject(Map<String, Object> p, int maxBlocks) {
        if (maxBlocks <= 0 || !"ACTIVE".equals(p.get("state"))) return 0;
        String[] blocks = String.valueOf(p.get("blocks")).split(" ");
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null) return 0;
        int perHour = plugin.getConfig().getInt("building.blocks-per-hour", 120);
        long intervalMs = Math.max(500L, (long) (3_600_000.0 / Math.max(1, perHour)));
        int done = stepWork(p, blocks, origin, maxBlocks);
        if (done > 0) nextPlaceAt.put(String.valueOf(p.get("id")), System.currentTimeMillis() + intervalMs);
        return done;
    }

    // ------------------------------------------------------------ §70 the construction law (1.5.34)

    /** The project's persisted construction bill (pending-blocks), as a working list. Absent field = empty bill; old saves load unchanged. */
    public static List<String> billOf(Map<String, Object> p) {
        Object b = p.get("pending-blocks");
        return new ArrayList<>(BuildMath.parseBill(b == null ? "" : String.valueOf(b)));
    }

    /** The project's persisted held set (held-entries): bill key → the material standing in the way. */
    public static Map<String, String> heldOf(Map<String, Object> p) {
        Object h = p.get("held-entries");
        return new LinkedHashMap<>(BuildMath.parseHeld(h == null ? "" : String.valueOf(h)));
    }

    /** §70.10: the one progress line for a project — BuildMath.progressLine fed from the project's own record, so the GUI and text legs render the identical string. */
    public static String progressLineFor(Map<String, Object> p) {
        String[] blocks = String.valueOf(p.getOrDefault("blocks", "")).split(" ");
        int total = String.valueOf(p.getOrDefault("blocks", "")).isBlank() ? 0 : blocks.length;
        int cursor = p.get("placed") instanceof Number n ? n.intValue() : 0;
        return BuildMath.progressLine(total, cursor, billOf(p), heldOf(p));
    }

    /** Persist bill + held back onto the project (empty = field removed, the §60 repair-blocks convention). */
    private static void saveBill(Map<String, Object> p, List<String> bill, Map<String, String> held) {
        if (bill.isEmpty()) p.remove("pending-blocks"); else p.put("pending-blocks", BuildMath.encodeBill(bill));
        String enc = BuildMath.encodeHeld(bill, held);
        if (enc.isEmpty()) p.remove("held-entries"); else p.put("held-entries", enc);
    }

    /**
     * §70: one step of construction work, shared by the live step
     * and the §37 remote step. The pure planner (BuildMath.runStep)
     * walks the construction bill first, then the cursor, bounded
     * by building.skip-window attempts past the last placement.
     * EVERY failure is a bill entry, never a halt: an unpayable
     * entry pends and posts its shortfall contract, an obstructed
     * entry is cleared in-step (§70.4) or pends held WITH the
     * obstruction named, foliage is cleared cell-locally under the
     * §35 protection predicate (§70.3). A step that places nothing
     * changes no placement state — the project idles, ACTIVE.
     * Returns how many entries were placed.
     */
    private int stepWork(Map<String, Object> p, String[] blocks, Location origin, int maxPlacements) {
        List<String> billSnapshot = billOf(p);
        List<String> bill = new ArrayList<>(billSnapshot);
        Map<String, String> held = heldOf(p);
        int[] cursor = { ((Number) p.get("placed")).intValue() };
        int[] placements = { 0 };
        int skipWindow = Math.max(1, plugin.getConfig().getInt("building.skip-window", 64));
        StepCtx ctx = new StepCtx(p, origin);
        BuildMath.runStep(BuildMath.attemptOrder(billSnapshot.size(), cursor[0], blocks.length), skipWindow, attempt -> {
            if (placements[0] >= maxPlacements) return null; // this step's placement budget is spent
            if (!"ACTIVE".equals(p.get("state"))) return null; // BLOCKED flip (tunnel geology) ends the step
            String entry;
            boolean fromBill = attempt.fromBill();
            if (fromBill) {
                entry = billSnapshot.get(attempt.index());
            } else {
                entry = blocks[attempt.index()];
                cursor[0] = Math.max(cursor[0], attempt.index() + 1); // visited, whatever the outcome
                // Already owed (a duplicate cell later in the layout): the bill attempt owns it.
                if (bill.contains(entry) || billHasKey(bill, entry)) return BuildMath.Outcome.RESOLVED;
            }
            BuildMath.Outcome o = attemptEntry(ctx, p, entry, bill, held);
            if (o == BuildMath.Outcome.PLACED) placements[0]++;
            return o;
        });
        p.put("placed", cursor[0]);
        saveBill(p, bill, held);
        if ("ACTIVE".equals(p.get("state"))) tryComplete(p, blocks, origin, bill, held);
        return placements[0];
    }

    private static boolean billHasKey(List<String> bill, String entry) {
        String key = BuildMath.billKey(entry);
        for (String e : bill) if (BuildMath.billKey(e).equals(key)) return true;
        return false;
    }

    /** Per-step lazily-resolved world facts (project chest, faction, other plans' cells). */
    private final class StepCtx {
        final Map<String, Object> p;
        final Location origin;
        final UUID factionId;
        Inventory chest;
        boolean chestResolved;
        FactionsHook.FactionInfo faction;
        boolean factionResolved;
        Set<String> otherPlanCells;

        StepCtx(Map<String, Object> p, Location origin) {
            this.p = p;
            this.origin = origin;
            this.factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
        }

        Inventory chest() {
            if (!chestResolved) { chest = chestInventoryAt(storeForProject(p, factionId).getOrDefault("material", "")); chestResolved = true; }
            return chest;
        }

        FactionsHook.FactionInfo faction() {
            if (!factionResolved) { faction = factions.byId(factionId); factionResolved = true; }
            return faction;
        }

        /** Absolute cells ("world,x,y,z") recorded in OTHER projects' plans — completed block maps and other ACTIVE layouts (§70.4 plan-vs-plan). */
        Set<String> otherPlanCells() {
            if (otherPlanCells != null) return otherPlanCells;
            otherPlanCells = new HashSet<>();
            String selfId = String.valueOf(p.get("id"));
            for (Map<String, Object> q : town.projects) {
                if (selfId.equals(String.valueOf(q.get("id")))) continue;
                String state = String.valueOf(q.get("state"));
                if (!"COMPLETE".equals(state) && !"ACTIVE".equals(state)) continue;
                Object qb = q.get("blocks");
                if (qb == null || String.valueOf(qb).isBlank()) continue;
                Location qo = parseLoc(String.valueOf(q.get("origin")));
                if (qo == null || qo.getWorld() == null) continue;
                boolean rel = "BUILDING".equals(q.get("kind"));
                boolean lift = "ROAD".equals(q.get("kind")) || "BRIDGE".equals(q.get("kind"));
                for (String e : String.valueOf(qb).split(" ")) {
                    var parsed = MaintenanceMath.parseEntry(e);
                    if (parsed.isEmpty()) continue;
                    var en = parsed.get();
                    int ax = rel ? qo.getBlockX() + en.dx() : en.dx();
                    int ay = rel ? qo.getBlockY() + en.dy() : en.dy() + (lift ? 1 : 0);
                    int az = rel ? qo.getBlockZ() + en.dz() : en.dz();
                    otherPlanCells.add(qo.getWorld().getName() + "," + ax + "," + ay + "," + az);
                }
            }
            return otherPlanCells;
        }
    }

    /** Perform one attempt against the world. The outcome feeds the planner; state flips (BLOCKED) surface as a null-safe ACTIVE check in the caller. */
    private BuildMath.Outcome attemptEntry(StepCtx ctx, Map<String, Object> p, String entry,
                                           List<String> bill, Map<String, String> held) {
        boolean tunnel = "TUNNEL".equals(p.get("kind")) || "SUBWAY".equals(p.get("kind"));
        boolean road = "ROAD".equals(p.get("kind")) || "BRIDGE".equals(p.get("kind"));
        if (entry.startsWith("C:")) {
            // Shipbuild consume entry: the ship is an abstract built asset at the port.
            Material want = Material.matchMaterial(entry.substring(2));
            if (want == null) { BuildMath.billRemoveKey(bill, BuildMath.billKey(entry)); return BuildMath.Outcome.RESOLVED; }
            if (!consume(ctx.chest(), want, 1)) {
                maybePostShortfallContract(p, want);
                BuildMath.billAdd(bill, entry);
                return BuildMath.Outcome.PENDED;
            }
            BuildMath.billRemoveKey(bill, BuildMath.billKey(entry));
            unpostMaterial(p, want.name());
            return BuildMath.Outcome.PLACED;
        }
        if (tunnel && entry.startsWith("R:")) {
            // Excavation entry "R:x,y,z": clear the block (never bedrock); lava/water stops the dig (§70.8: geology survives).
            String[] rp = entry.substring(2).split(",");
            Location target = new Location(ctx.origin.getWorld(),
                    Integer.parseInt(rp[0]), Integer.parseInt(rp[1]), Integer.parseInt(rp[2]));
            Material existing = target.getBlock().getType();
            if (existing == Material.LAVA || existing == Material.WATER) {
                p.put("state", "BLOCKED");
                NpcEvents.emit(plugin, "project", String.valueOf(p.get("faction-name")), "",
                        String.valueOf(p.get("faction-name")) + " tunnel dig STOPPED: hit "
                                + existing.name().toLowerCase() + " - engineers report and hold (SPEC transport).");
                return BuildMath.Outcome.PENDED;
            }
            if (existing != Material.BEDROCK && existing != Material.AIR && existing != Material.CAVE_AIR) {
                target.getBlock().setType(Material.AIR);
                int spoil = ((Number) p.getOrDefault("spoil", 0)).intValue() + 1;
                p.put("spoil", spoil);
                if (spoil % 4 == 0) { // spoil is hauled to the material chest (TransportMath.tunnelSpoil ratio)
                    Inventory chest3 = ctx.chest();
                    if (chest3 != null) chest3.addItem(new ItemStack(Material.COBBLESTONE, 1));
                }
            }
            return BuildMath.Outcome.PLACED;
        }
        var parsed = MaintenanceMath.parseEntry(entry);
        if (parsed.isEmpty()) return BuildMath.Outcome.RESOLVED;
        var e = parsed.get();
        Material mat = Material.matchMaterial(e.material());
        String key = e.key();
        if (mat == null) { BuildMath.billRemoveKey(bill, key); held.remove(key); return BuildMath.Outcome.RESOLVED; }
        // §76 (1.5.39): the STOCK form of the entry's material — a WATER
        // entry (the farm channel) is stocked and consumed as a
        // WATER_BUCKET; every other material stocks as itself.
        Material stockMat = Material.matchMaterial(stockMaterialName(e.material()));
        Location target = (road || tunnel)
                ? new Location(ctx.origin.getWorld(), e.dx(), e.dy() + 1, e.dz())
                : ctx.origin.clone().add(e.dx(), e.dy(), e.dz());
        // §75 (1.5.38): a bed entry places the WHOLE bed (both cells,
        // correct facing) — never a lone half via the generic path.
        if (BedMath.isBed(e.material()) && "BUILDING".equals(p.get("kind"))) {
            return attemptBedEntry(ctx, p, entry, bill, held, e, mat);
        }
        Block block = target.getBlock();
        Material standing = block.getType();
        if (standing == mat) { // already standing (restored by anyone, or placed before a restart): off the bill, no double-pay
            BuildMath.billRemoveKey(bill, key);
            held.remove(key);
            return BuildMath.Outcome.RESOLVED;
        }
        // Classify what stands in the cell (§70.3/§70.4 — the pure BuildMath judge).
        BuildMath.ClearDecision decision = classifyStanding(ctx, target, block);
        switch (decision.kind()) {
            case HELD -> {
                BuildMath.billAdd(bill, entry);
                String prev = held.put(key, standing.name());
                if (!standing.name().equals(prev)) { // first hold (or a changed obstruction): name it once, on the event rail
                    NpcEvents.emit(plugin, "project", String.valueOf(p.get("faction-name")), "",
                            String.valueOf(p.get("faction-name")) + " — build held at " + target.getBlockX() + "," + target.getBlockY() + "," + target.getBlockZ()
                                    + ": a " + standing.name() + " stands in the way of " + e.material() + " — the build continues around it.");
                }
                return BuildMath.Outcome.PENDED;
            }
            case FOLIAGE, CLEAR -> {
                // Stock is checked BEFORE anything is cleared: an unpayable entry pends with the cell untouched.
                if (!chestHas(ctx.chest(), stockMat)) {
                    maybePostShortfallContract(p, stockMat);
                    BuildMath.billAdd(bill, entry);
                    held.remove(key);
                    return BuildMath.Outcome.PENDED;
                }
                if (decision.kind() == BuildMath.CellClass.FOLIAGE) {
                    if (TerraformMath.isLog(standing.name()) || TerraformMath.isLeaves(standing.name())) {
                        // §70.12 (1.5.38): fell the WHOLE tree at the step that
                        // needs the first cell — trunk + connected canopy, the
                        // harvest (logs + natural leaf drops) riding the haul
                        // rail into the project chest via SitePrep. A protected
                        // tree (recorded base/log) clears nothing: the entry
                        // pends HELD with the tree named.
                        var fell = sitePrep.fellTreeForStep(ctx.faction(), target.getWorld(),
                                target.getBlockX(), target.getBlockY(), target.getBlockZ(), ctx.chest(), target);
                        if (fell.outcome() == SitePrep.FellOutcome.PROTECTED) {
                            BuildMath.billAdd(bill, entry);
                            String prev = held.put(key, standing.name());
                            if (!standing.name().equals(prev)) {
                                NpcEvents.emit(plugin, "project", String.valueOf(p.get("faction-name")), "",
                                        String.valueOf(p.get("faction-name")) + " — build held at " + target.getBlockX() + "," + target.getBlockY() + "," + target.getBlockZ()
                                                + ": a protected tree (" + standing.name() + ") stands in the way of " + e.material() + " — the build continues around it.");
                            }
                            return BuildMath.Outcome.PENDED;
                        }
                        if (fell.outcome() == SitePrep.FellOutcome.NOT_A_TREE) {
                            block.setType(Material.AIR);
                            if (TerraformMath.isLog(standing.name())) haulLog(ctx, standing, target);
                        }
                        // FELLED: the cell is air now — fall through to placement.
                    } else {
                        block.setType(Material.AIR); // light vegetation: vanishes, as shipped
                    }
                } else {
                    if (decision.dropAtCell()) target.getWorld().dropItemNaturally(target, new ItemStack(standing, 1)); // the player's property, recoverable where it stood
                    block.setType(Material.AIR);
                }
                // fall through to the paid placement below (same step — clearing is not separately rate-charged)
            }
            case OPEN -> { /* place directly */ }
        }
        if (!consume(ctx.chest(), stockMat, 1)) {
            maybePostShortfallContract(p, stockMat);
            BuildMath.billAdd(bill, entry);
            held.remove(key);
            return BuildMath.Outcome.PENDED;
        }
        block.setType(mat);
        BuildMath.billRemoveKey(bill, key);
        held.remove(key);
        unpostMaterial(p, stockMat.name());
        return BuildMath.Outcome.PLACED;
    }

    /** The §70.3/§70.4 classifier facts for one live cell, gathered once (shared by the generic step and the §75 bed branch). */
    private BuildMath.ClearDecision classifyStanding(StepCtx ctx, Location target, Block block) {
        Material standing = block.getType();
        boolean registryPlaced = core != null && core.available()
                && core.isPlayerPlaced(target.getWorld().getName(), target.getBlockX(), target.getBlockY(), target.getBlockZ());
        boolean foliageShape = BuildMath.isFoliage(standing.name()) && !registryPlaced;
        FactionsHook.FactionInfo f = ctx.faction();
        boolean terraformOn = foliageShape && f != null && sitePrep.terraformOn(f);
        boolean protectionReady = foliageShape && f != null && sitePrep.protectionReady(f, target.getWorld());
        String foliageRejection = (foliageShape && terraformOn && protectionReady && f != null)
                ? sitePrep.foliageRejection(f, target.getWorld(), target.getBlockX(), target.getBlockY(), target.getBlockZ()) : null;
        FactionsHook.FactionInfo claimOwner = factions.available() ? factions.claimOwnerAt(target) : null;
        return BuildMath.classify(new BuildMath.CellFacts(
                standing.name(),
                block.getState() instanceof TileState,
                registryPlaced,
                ctx.otherPlanCells().contains(target.getWorld().getName() + "," + target.getBlockX() + "," + target.getBlockY() + "," + target.getBlockZ()),
                // §70.4 (audit fix): the claim fact is "not the building town's own
                // claim" — an UNCLAIMED cell (claimOwner null) is outside it exactly
                // as a foreign-owned one is, so a solid there pends HELD, named.
                BuildMath.outsideOwnClaim(claimOwner == null ? null : claimOwner.id().toString(),
                        ctx.factionId == null ? null : ctx.factionId.toString()),
                foliageRejection, protectionReady, terraformOn,
                plugin.getConfig().getBoolean("building.clear-obstructions", true)));
    }

    /** Place one whole bed: FOOT at the pair's anchor, HEAD at the partner, one shared facing. Physics off so neither half pops. */
    static void placeBed(Block foot, Block head, String facingName, Material mat) {
        BlockFace face = BlockFace.valueOf(facingName);
        Bed footData = (Bed) mat.createBlockData();
        footData.setPart(Bed.Part.FOOT);
        footData.setFacing(face);
        foot.setBlockData(footData, false);
        Bed headData = (Bed) mat.createBlockData();
        headData.setPart(Bed.Part.HEAD);
        headData.setFacing(face);
        head.setBlockData(headData, false);
    }

    /**
     * §75 (1.5.38): one bed entry places the WHOLE bed. Both cells
     * are judged first (the pair stands or pends together): a cell
     * already holding the bed material is done; a legacy wool cell
     * at a bed position is conversion-clearable (an ACTIVE project
     * mid-migration); any other standing block goes through the
     * §70 classifier — HELD pends BOTH entries with the obstruction
     * named, foliage fells whole (§70.12), CLEAR drops registry-
     * provable property at the cell. Stock: exactly ONE bed item,
     * checked before anything is cleared.
     */
    private BuildMath.Outcome attemptBedEntry(StepCtx ctx, Map<String, Object> p, String entry,
                                              List<String> bill, Map<String, String> held,
                                              MaintenanceMath.BlockEntry e, Material mat) {
        List<String> all = List.of(String.valueOf(p.getOrDefault("blocks", "")).split(" "));
        BedMath.BedPair pair = BedMath.pairContaining(all, e.key());
        if (pair == null) { // a lone bed entry (no adjacent partner in the plan): nothing sane to place
            BuildMath.billRemoveKey(bill, e.key());
            held.remove(e.key());
            return BuildMath.Outcome.RESOLVED;
        }
        record Cell(BedMath.Entry plan, Block block, Location loc) {}
        List<Cell> cells = List.of(
                new Cell(pair.foot(), ctx.origin.clone().add(pair.foot().dx(), pair.foot().dy(), pair.foot().dz()).getBlock(),
                        ctx.origin.clone().add(pair.foot().dx(), pair.foot().dy(), pair.foot().dz())),
                new Cell(pair.head(), ctx.origin.clone().add(pair.head().dx(), pair.head().dy(), pair.head().dz()).getBlock(),
                        ctx.origin.clone().add(pair.head().dx(), pair.head().dy(), pair.head().dz())));
        if (cells.get(0).block().getType() == mat && cells.get(1).block().getType() == mat) {
            BuildMath.billRemoveKey(bill, pair.foot().key());
            BuildMath.billRemoveKey(bill, pair.head().key());
            held.remove(pair.foot().key());
            held.remove(pair.head().key());
            return BuildMath.Outcome.RESOLVED;
        }
        // Pend the pair together: both plan entries on the bill.
        Runnable billPair = () -> {
            BuildMath.billAdd(bill, pair.foot().raw());
            BuildMath.billAdd(bill, pair.head().raw());
        };
        List<Block> toClear = new ArrayList<>();
        for (Cell cell : cells) {
            if (cell.block().getType() == mat) continue;
            String s = cell.block().getType().name();
            if (BedMath.isBedWool(s)) { toClear.add(cell.block()); continue; } // conversion completing itself
            BuildMath.ClearDecision d = classifyStanding(ctx, cell.loc(), cell.block());
            switch (d.kind()) {
                case HELD -> {
                    billPair.run();
                    String prev = held.put(cell.plan().key(), s);
                    if (!s.equals(prev)) {
                        NpcEvents.emit(plugin, "project", String.valueOf(p.get("faction-name")), "",
                                String.valueOf(p.get("faction-name")) + " — build held at " + cell.loc().getBlockX() + "," + cell.loc().getBlockY() + "," + cell.loc().getBlockZ()
                                        + ": a " + s + " stands in the way of " + mat.name() + " — the build continues around it.");
                    }
                    return BuildMath.Outcome.PENDED;
                }
                case FOLIAGE -> {
                    if (TerraformMath.isLog(s) || TerraformMath.isLeaves(s)) {
                        var fell = sitePrep.fellTreeForStep(ctx.faction(), cell.loc().getWorld(),
                                cell.loc().getBlockX(), cell.loc().getBlockY(), cell.loc().getBlockZ(), ctx.chest(), cell.loc());
                        if (fell.outcome() == SitePrep.FellOutcome.PROTECTED) {
                            billPair.run();
                            held.put(cell.plan().key(), s);
                            return BuildMath.Outcome.PENDED;
                        }
                        if (fell.outcome() == SitePrep.FellOutcome.NOT_A_TREE) toClear.add(cell.block());
                        // FELLED: the cell is air now.
                    } else {
                        toClear.add(cell.block());
                    }
                }
                case CLEAR -> {
                    if (d.dropAtCell()) cell.loc().getWorld().dropItemNaturally(cell.loc(), new ItemStack(cell.block().getType(), 1));
                    toClear.add(cell.block());
                }
                case OPEN -> { /* place directly */ }
            }
        }
        if (!chestHas(ctx.chest(), mat)) {
            maybePostShortfallContract(p, mat);
            billPair.run();
            return BuildMath.Outcome.PENDED;
        }
        for (Block b : toClear) b.setType(Material.AIR);
        if (!consume(ctx.chest(), mat, 1)) { // raced stock: pend clean; cells were judged clearable
            maybePostShortfallContract(p, mat);
            billPair.run();
            return BuildMath.Outcome.PENDED;
        }
        placeBed(cells.get(0).block(), cells.get(1).block(), pair.facing(), mat);
        BuildMath.billRemoveKey(bill, pair.foot().key());
        BuildMath.billRemoveKey(bill, pair.head().key());
        held.remove(pair.foot().key());
        held.remove(pair.head().key());
        unpostMaterial(p, mat.name());
        return BuildMath.Outcome.PLACED;
    }

    /** §76 (1.5.39): the stocked form of a layout material — WATER is stocked as WATER_BUCKET (a bucket is the only inventory form of water); everything else stocks as itself. */
    static String stockMaterialName(String entryMaterial) {
        return "WATER".equals(entryMaterial) ? "WATER_BUCKET" : entryMaterial;
    }

    /** §70.3 haul rail: a cleared log routes to the project's material chest (SitePrep.routeHaul's shape); what doesn't fit drops at the cell. */
    private void haulLog(StepCtx ctx, Material log, Location at) {
        Inventory chest = ctx.chest();
        if (chest != null) {
            var overflow = chest.addItem(new ItemStack(log, 1));
            if (overflow.isEmpty()) return;
        }
        at.getWorld().dropItemNaturally(at, new ItemStack(log, 1));
    }

    private static boolean chestHas(Inventory inv, Material mat) {
        if (inv == null) return false;
        for (ItemStack it : inv.getContents()) if (it != null && it.getType() == mat && it.getAmount() > 0) return true;
        return false;
    }

    /** §70.6: a material leaves the posted set when an entry of that material places again — a later second stock-out posts afresh. */
    private void unpostMaterial(Map<String, Object> p, String material) {
        Set<String> posted = BuildMath.parsePostedSet(String.valueOf(p.getOrDefault("contractPostedFor", "")));
        if (posted.remove(material)) p.put("contractPostedFor", BuildMath.encodePostedSet(posted));
    }

    /**
     * §70.9: the completion judge, run when a step leaves the
     * cursor swept. Completion = all entries STANDING: the bill
     * must hold no unheld entries, and a verification scan of the
     * recorded map (BUILDING projects) must find every observed
     * visited cell standing — unobserved cells defer the verdict
     * to a later step/pass, and observed-missing cells fold back
     * onto the bill instead of completing over a hole.
     */
    private void tryComplete(Map<String, Object> p, String[] blocks, Location origin, List<String> bill, Map<String, String> held) {
        int cursor = ((Number) p.get("placed")).intValue();
        if (cursor < blocks.length) return;
        if (BuildMath.pendingCount(bill, held) > 0) return;
        int missing = 0, unobserved = 0;
        if ("BUILDING".equals(p.get("kind")) && origin != null && origin.getWorld() != null) {
            World w = origin.getWorld();
            for (int i = 0; i < cursor && i < blocks.length; i++) {
                var parsed = MaintenanceMath.parseEntry(blocks[i]);
                if (parsed.isEmpty()) continue;
                var e = parsed.get();
                if (e.material() == null || e.material().equals("AIR") || e.material().equals("CAVE_AIR")) continue;
                int bx = origin.getBlockX() + e.dx(), by = origin.getBlockY() + e.dy(), bz = origin.getBlockZ() + e.dz();
                if (!w.isChunkLoaded(bx >> 4, bz >> 4)) { unobserved++; continue; }
                Material now = w.getBlockAt(bx, by, bz).getType();
                if (now.name().equals(e.material())) continue;
                if (held.containsKey(e.key()) && now.name().equals(held.get(e.key()))) continue; // the recorded hold still stands: completes WITH it
                missing++;
                BuildMath.billAdd(bill, blocks[i]); // observed missing: back on the bill, never completed over
            }
            if (missing > 0) { saveBill(p, bill, held); return; }
        }
        var verdict = BuildMath.completionVerdict(true, bill, held, missing, unobserved);
        if (verdict == BuildMath.Completion.COMPLETE || verdict == BuildMath.Completion.COMPLETE_WITH_HOLDS) {
            saveBill(p, bill, held);
            completeProject(p);
        }
    }

    private void maybePostShortfallContract(Map<String, Object> p, Material mat) {
        maybePostShortfallContract(p, mat, "contractPostedFor");
    }

    /**
     * The shortfall-contract rail, shared by build steps (dedupe key
     * "contractPostedFor") and §60 repairs (dedupe key
     * "repairContractPostedFor" — a completed project's build-phase
     * key must not mute its repair-phase contracts). Returns true
     * when a contract was actually posted.
     *
     * §70.6 (1.5.34): the dedupe is a SET of material names
     * (comma-joined; a legacy single value parses as a one-element
     * set) — one open contract per missing material per project,
     * each riding its own §70.7 clock.
     *
     * §70 GAP-2: before honouring the dedupe, the stall path
     * verifies the board — a live OPEN/ACCEPTED contract carrying
     * this project's description + item. No live contract means
     * the flag is stale (a hauler filled it, or it expired —
     * Companies never tells NPCs either way): the material leaves
     * the set and re-posts on the spot, so a second stock-out of
     * the same material always runs a fresh clock.
     */
    private boolean maybePostShortfallContract(Map<String, Object> p, Material mat, String postedKey) {
        if (companies == null || !companies.available()) return false;
        Set<String> posted = BuildMath.parsePostedSet(String.valueOf(p.getOrDefault(postedKey, "")));
        UUID factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
        if (posted.contains(mat.name())) {
            boolean live = companies.liveSupplyContractExists(factionId,
                    "Town project supply: " + p.get("template"), mat.name());
            if (!BuildMath.flagStale(posted, mat.name(), live)) return false; // a live contract stands: dedupe honoured
            posted.remove(mat.name()); // stale flag: drop it and fall through to a fresh post
            p.put(postedKey, BuildMath.encodePostedSet(posted));
        }
        FactionsHook.FactionInfo f = factions.byId(factionId);
        if (f == null) return false;
        int qty = 64;
        double reward = DeliveryMath.contractPrice(qty * 2.0, 1);
        // §52 (1.5.15): the project's player escrow spends FIRST — the treasury covers only
        // the unfunded remainder, and a failed post refunds both sides exactly.
        var escrow = com.argutus.npcs.store.PropertyData.escrowFor(town.propertyEscrows,
                String.valueOf(p.getOrDefault("town-id", "")), String.valueOf(p.get("template")),
                factionId.toString(), false);
        double drawn = escrow == null ? 0 : com.argutus.npcs.store.PropertyData.escrowDraw(escrow, reward);
        double treasuryDue = reward - drawn;
        if (treasuryDue > 0 && !factions.treasuryWithdraw(factionId, treasuryDue)) {
            if (escrow != null) com.argutus.npcs.store.PropertyData.escrowRefundDraw(escrow, drawn);
            return false;
        }
        UUID ct = companies.postDeliveryContract("FACTION", factionId, f.name(), f.governmentId(),
                mat.name(), qty, "Town project supply: " + p.get("template"), reward, 72);
        if (ct == null) {
            if (treasuryDue > 0) factions.treasuryDeposit(factionId, treasuryDue); // refund escrow on failure
            if (escrow != null) com.argutus.npcs.store.PropertyData.escrowRefundDraw(escrow, drawn);
            return false;
        }
        posted.add(mat.name());
        p.put(postedKey, BuildMath.encodePostedSet(posted));
        // §67 (1.5.25): stamp the Companies 1.3.4 delivery rail — origin is the
        // project's own town (capital when the project carries no town id) and
        // the delivery point is that town's material chest, passed through as-is.
        com.argutus.npcs.model.Town bt = null;
        String btid = String.valueOf(p.getOrDefault("town-id", ""));
        for (com.argutus.npcs.model.Town cand : town.towns) if (cand.id.equals(btid)) { bt = cand; break; }
        if (bt == null) bt = town.capitalOf(factionId.toString());
        Map<String, String> bstore = bt != null ? town.storeFor(com.argutus.npcs.TownManager.storeKey(bt))
                : town.storeFor(com.argutus.npcs.NpcManager.factionKey(factionId));
        companies.stampDelivery(ct, bt != null ? bt.name : f.name(), bstore.getOrDefault("material", ""));
        plugin.getLogger().info("Posted supply contract " + ct + " for " + mat.name() + " x" + qty + " (" + f.name() + ")");
        return true;
    }

    // ------------------------------------------------------------ §60 citizen maintenance (1.5.19)

    /** The recorded design entries of a BUILDING project (its persisted layout), parsed; malformed entries skipped. */
    private static List<MaintenanceMath.BlockEntry> recordedEntriesOf(Map<String, Object> p) {
        List<MaintenanceMath.BlockEntry> out = new ArrayList<>();
        Object blocks = p.get("blocks");
        if (blocks == null) return out;
        for (String e : String.valueOf(blocks).split(" ")) MaintenanceMath.parseEntry(e).ifPresent(out::add);
        return out;
    }

    /**
     * §60 DETECTION: compare one completed building's recorded block
     * map against the live world and diff it (MaintenanceMath). Only
     * positions in LOADED chunks are observed — an unloaded position
     * is unknown, never damage, and no chunk is ever loaded by the
     * scan. The scan walks a round-robin window of at most scanCap
     * entries per call (the cursor is transient engine state), so a
     * large building is fully swept over successive passes.
     */
    public MaintenanceMath.Diff scanProjectDamage(Map<String, Object> p, int scanCap) {
        return scanProjectDamage(p, scanCap, false);
    }

    /**
     * §70.5 (1.5.34): the §60 scan turned on an ACTIVE project —
     * restricted to the VISITED prefix (entry index &lt; placed):
     * entries never visited are the cursor's business, not damage.
     */
    public MaintenanceMath.Diff scanActiveProjectDamage(Map<String, Object> p, int scanCap) {
        return scanProjectDamage(p, scanCap, true);
    }

    private MaintenanceMath.Diff scanProjectDamage(Map<String, Object> p, int scanCap, boolean visitedPrefixOnly) {
        MaintenanceMath.Diff empty = new MaintenanceMath.Diff(List.of(), List.of(), List.of(), Map.of());
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null || origin.getWorld() == null) return empty;
        List<MaintenanceMath.BlockEntry> entries = recordedEntriesOf(p);
        if (visitedPrefixOnly) {
            int placed = p.get("placed") instanceof Number n ? n.intValue() : 0;
            entries = entries.subList(0, Math.min(Math.max(0, placed), entries.size()));
        }
        if (entries.isEmpty()) return empty;
        String id = String.valueOf(p.get("id"));
        int cursor = maintenanceCursors.getOrDefault(id, 0);
        MaintenanceMath.Window win = MaintenanceMath.window(entries.size(), cursor, scanCap);
        if (win.count() <= 0) return empty;
        World w = origin.getWorld();
        Map<String, String> recorded = new LinkedHashMap<>();
        Map<String, String> observed = new HashMap<>();
        for (int i = 0; i < win.count(); i++) {
            MaintenanceMath.BlockEntry e = entries.get(Math.floorMod(win.start() + i, entries.size()));
            recorded.put(e.key(), e.material());
            int bx = origin.getBlockX() + e.dx(), by = origin.getBlockY() + e.dy(), bz = origin.getBlockZ() + e.dz();
            if (!w.isChunkLoaded(bx >> 4, bz >> 4)) continue; // unloaded: unobserved — the scan never loads a chunk
            observed.put(e.key(), w.getBlockAt(bx, by, bz).getType().name());
        }
        maintenanceCursors.put(id, MaintenanceMath.advanceCursor(entries.size(), cursor, win.count()));
        return MaintenanceMath.diff(recorded, observed, REPLACEABLE_NAMES);
    }

    /**
     * §70.5 (1.5.34): one Director-pass beat for an ACTIVE BUILDING
     * project — the §60 scan over the visited prefix, folded into
     * the construction bill: a visited entry observed missing OR
     * altered joins the bill (during construction the plan
     * outranks the edit; §70.4's classifier judges the standing
     * block when the bill is worked — the deliberate divergence
     * from §60's hands-off altered rule, whose boundary is the
     * completion flip). A visited entry observed intact leaves
     * the bill unworked (§70.5 self-healing). Ends with the §70.9
     * completion verdict for cursor-swept projects.
     */
    public void constructionPass(Map<String, Object> p, int scanCap) {
        if (!"ACTIVE".equals(p.get("state")) || !"BUILDING".equals(p.get("kind"))) return;
        MaintenanceMath.Diff diff = scanActiveProjectDamage(p, scanCap);
        List<String> bill = billOf(p);
        Map<String, String> held = heldOf(p);
        for (String k : diff.intactKeys()) { BuildMath.billRemoveKey(bill, k); held.remove(k); }
        Map<String, String> byKey = new LinkedHashMap<>();
        for (MaintenanceMath.BlockEntry e : recordedEntriesOf(p)) byKey.put(e.key(), e.encode());
        for (MaintenanceMath.BlockEntry e : diff.missing()) BuildMath.billAdd(bill, e.encode());
        for (String k : diff.alteredKeys()) {
            String entry = byKey.get(k);
            if (entry != null) BuildMath.billAdd(bill, entry);
        }
        saveBill(p, bill, held);
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin != null) tryComplete(p, String.valueOf(p.get("blocks")).split(" "), origin, bill, held);
    }

    /** The outcome of one §60 repair step over one building's outstanding repair bill. */
    public record RepairOutcome(int restored, Map<String, Integer> materials, List<String> remainingBill,
                                String stalledMaterial, int stalledShortfall, boolean contractPosted,
                                int droppedAltered) {}

    /** §75 (1.5.38): the boot-time bed migration's totals. */
    public record BedMigrationResult(int projectsTouched, int pairsConverted, int cellsTouched, int pairsDeferred, int projectsStamped) {}

    /**
     * §75 (1.5.38) — BOOT-TIME BED CONVERSION, idempotent, recorded.
     * Scans persisted BUILDING projects whose stored block map still
     * carries a pre-1.5.38 wool bed pair (one WHITE_WOOL + one
     * RED_WOOL, adjacent) and converts each pair to a real RED_BED:
     *
     *  - COMPLETE projects: the record pair converts ONLY when the
     *    world still matches the record exactly (both cells hold
     *    their recorded wool) — then both world cells become the
     *    bed's halves in the same pass, so §60 maintains the BED and
     *    never "repairs" it back to wool. A mismatched pair (a cell
     *    no longer holds its wool) is SKIPPED and logged: record and
     *    world stay wool under §60's care, exactly as designed.
     *  - ACTIVE projects: the record pair ALWAYS converts (the plan
     *    is the plan). IN-FLIGHT-CELL DECISION (named): the world
     *    swap happens IN THE SAME PASS — any already-placed wool
     *    cell (vanilla's house 2 has its white half placed) is
     *    replaced by the corresponding bed half immediately, when
     *    every cell of the pair is settable (its wool, air, or
     *    replaceable vegetation) and at least one cell holds wool.
     *    An obstructed cell leaves the world alone: the engine's
     *    bed branch treats the standing wool as conversion-
     *    clearable and pends the obstruction HELD under §70.
     *  - A pair in an unloaded chunk DEFERS (record untouched) and
     *    retries next boot. Conversion never halts a build.
     *
     * Runs once per project: a project whose pairs are all resolved
     * (converted or permanently skipped) is stamped `beds-migrated`
     * with its converted count and never rescanned; a project with
     * no wool pairs needs no stamp — the state check IS the record.
     * Per-project log: pairs converted, cells touched, deferred.
     */
    public BedMigrationResult migrateBedPairs() {
        int touched = 0, converted = 0, cellsTouched = 0, deferredTotal = 0, stamped = 0;
        for (Map<String, Object> p : town.projects) {
            if (!"BUILDING".equals(p.get("kind"))) continue;
            if (p.containsKey("beds-migrated")) continue;
            Object b = p.get("blocks");
            if (b == null || String.valueOf(b).isBlank()) continue;
            List<String> entries = new ArrayList<>(List.of(String.valueOf(b).split(" ")));
            List<BedMath.WoolPair> woolPairs = BedMath.woolPairs(entries);
            if (woolPairs.isEmpty()) continue;
            boolean complete = "COMPLETE".equals(p.get("state"));
            Location origin = parseLoc(String.valueOf(p.get("origin")));
            int projConverted = 0, projCells = 0, projDeferred = 0, projSkipped = 0;
            boolean changed = false;
            for (BedMath.WoolPair wp : woolPairs) {
                if (origin == null || origin.getWorld() == null) {
                    if (!complete) { // ACTIVE, origin unreadable: the record still converts (plan is the plan)
                        entries = BedMath.replacePair(entries, wp);
                        changed = true;
                        projConverted++;
                    } else {
                        projSkipped++;
                    }
                    continue;
                }
                World w = origin.getWorld();
                int fx = origin.getBlockX() + wp.foot().dx(), fy = origin.getBlockY() + wp.foot().dy(), fz = origin.getBlockZ() + wp.foot().dz();
                int hx = origin.getBlockX() + wp.head().dx(), hy = origin.getBlockY() + wp.head().dy(), hz = origin.getBlockZ() + wp.head().dz();
                if (!w.isChunkLoaded(fx >> 4, fz >> 4) || !w.isChunkLoaded(hx >> 4, hz >> 4)) { projDeferred++; continue; }
                Block foot = w.getBlockAt(fx, fy, fz);
                Block head = w.getBlockAt(hx, hy, hz);
                boolean footWool = foot.getType().name().equals(wp.foot().material());
                boolean headWool = head.getType().name().equals(wp.head().material());
                if (complete) {
                    if (footWool && headWool) {
                        placeBed(foot, head, BedMath.facingOf(wp.foot(), wp.head()), Material.RED_BED);
                        entries = BedMath.replacePair(entries, wp);
                        changed = true;
                        projConverted++;
                        projCells += 2;
                    } else {
                        projSkipped++; // world no longer matches the record: §60 keeps caring for the wool pair
                    }
                } else {
                    boolean footSet = footWool || REPLACEABLE_NAMES.contains(foot.getType().name());
                    boolean headSet = headWool || REPLACEABLE_NAMES.contains(head.getType().name());
                    if ((footWool || headWool) && footSet && headSet) {
                        placeBed(foot, head, BedMath.facingOf(wp.foot(), wp.head()), Material.RED_BED);
                        projCells += (footSet ? 1 : 0) + (headSet ? 1 : 0);
                    }
                    entries = BedMath.replacePair(entries, wp);
                    changed = true;
                    projConverted++;
                }
            }
            if (changed) {
                p.put("blocks", String.join(" ", entries));
                touched++;
            }
            converted += projConverted;
            cellsTouched += projCells;
            deferredTotal += projDeferred;
            if (projDeferred == 0) { p.put("beds-migrated", projConverted); stamped++; }
            plugin.getLogger().info("§75 bed migration — " + String.valueOf(p.getOrDefault("template", "building"))
                    + " project " + String.valueOf(p.get("id")) + " (" + String.valueOf(p.get("state")) + "): pairs converted "
                    + projConverted + ", cells touched " + projCells + ", deferred " + projDeferred
                    + (projSkipped > 0 ? ", skipped (world/record mismatch) " + projSkipped : "") + ".");
        }
        return new BedMigrationResult(touched, converted, cellsTouched, deferredTotal, stamped);
    }

    /**
     * §60 REPAIR: restore up to maxBlocks entries of the building's
     * repair bill, one block at a time like a build step — a block
     * is placed only into air/vegetation (REPLACEABLE), only in a
     * loaded chunk, and only after its material is consumed from
     * the project's own store chest (storeForProject: the town's
     * material chest, §36/§58 store rules). Every placement is
     * re-verified against the live world at the moment it happens.
     * Entries whose spot is now occupied by a different solid block
     * are dropped from the bill unrestored (altered — hands off;
     * a later scan re-bills them if the spot ever clears). A stock
     * shortfall stops the step, posts the project's repair supply
     * contract on the existing §21/§50 rail, and reports the stall.
     */
    public RepairOutcome repairStepProject(Map<String, Object> p, List<String> billEntries, int maxBlocks) {
        List<String> remaining = new ArrayList<>();
        Map<String, Integer> materials = new TreeMap<>();
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null || origin.getWorld() == null || maxBlocks <= 0) {
            return new RepairOutcome(0, materials, new ArrayList<>(billEntries), null, 0, false, 0);
        }
        World w = origin.getWorld();
        UUID factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
        Inventory chest = null;
        boolean chestResolved = false;
        int restored = 0, droppedAltered = 0;
        List<String> recordedStrs = recordedEntriesOf(p).stream().map(MaintenanceMath.BlockEntry::encode).toList();
        int i = 0;
        for (; i < billEntries.size(); i++) {
            String entryStr = billEntries.get(i);
            if (restored >= maxBlocks) { remaining.add(entryStr); continue; }
            var parsed = MaintenanceMath.parseEntry(entryStr);
            if (parsed.isEmpty()) continue; // malformed bill entry: drop it, never act on it
            MaintenanceMath.BlockEntry e = parsed.get();
            int bx = origin.getBlockX() + e.dx(), by = origin.getBlockY() + e.dy(), bz = origin.getBlockZ() + e.dz();
            if (!w.isChunkLoaded(bx >> 4, bz >> 4)) { remaining.add(entryStr); continue; } // not verifiable now: stays billed
            Block block = w.getBlockAt(bx, by, bz);
            Material cur = block.getType();
            if (cur.name().equals(e.material())) continue; // already as designed (fixed by anyone): off the bill
            if (!REPLACEABLE.contains(cur)) { droppedAltered++; continue; } // a different solid stands there: hands off, off the bill
            Material mat = Material.matchMaterial(e.material());
            if (mat == null) continue;
            if (BedMath.isBed(e.material())) {
                // §75 (1.5.38): a repair places the WHOLE bed. The partner
                // cell must be placeable too (replaceable, or already the
                // bed — a lone surviving half); a different solid there is
                // altered: hands off, off the bill. One bed item restores
                // both cells; the partner's own bill entry then reads
                // standing and leaves the bill on its own pass.
                BedMath.BedPair pair = BedMath.pairContaining(recordedStrs, e.key());
                if (pair == null) continue; // a lone bed entry: drop it, never place half a bed
                BedMath.Entry partnerEntry = pair.foot().key().equals(e.key()) ? pair.head() : pair.foot();
                int px = origin.getBlockX() + partnerEntry.dx(), py = origin.getBlockY() + partnerEntry.dy(),
                        pz = origin.getBlockZ() + partnerEntry.dz();
                if (!w.isChunkLoaded(px >> 4, pz >> 4)) { remaining.add(entryStr); continue; }
                Block partner = w.getBlockAt(px, py, pz);
                if (partner.getType() != mat && !REPLACEABLE.contains(partner.getType())) { droppedAltered++; continue; }
                if (!chestResolved) { chest = chestInventoryAt(storeForProject(p, factionId).getOrDefault("material", "")); chestResolved = true; }
                if (!consume(chest, mat, 1)) {
                    int shortfall = 0;
                    for (int j = i; j < billEntries.size(); j++) {
                        var tail = MaintenanceMath.parseEntry(billEntries.get(j));
                        if (tail.isPresent() && tail.get().material().equals(mat.name())) shortfall++;
                    }
                    boolean posted = maybePostShortfallContract(p, mat, "repairContractPostedFor");
                    remaining.add(entryStr);
                    for (int j = i + 1; j < billEntries.size(); j++) remaining.add(billEntries.get(j));
                    return new RepairOutcome(restored, materials, remaining, mat.name(), shortfall, posted, droppedAltered);
                }
                Block footBlock = pair.foot().key().equals(e.key()) ? block : partner;
                Block headBlock = pair.foot().key().equals(e.key()) ? partner : block;
                placeBed(footBlock, headBlock, pair.facing(), mat);
                restored++;
                materials.merge(mat.name(), 1, Integer::sum);
                continue;
            }
            if (!chestResolved) { chest = chestInventoryAt(storeForProject(p, factionId).getOrDefault("material", "")); chestResolved = true; }
            Material stockMat = Material.matchMaterial(stockMaterialName(e.material())); // §76: WATER repairs draw buckets
            if (!consume(chest, stockMat, 1)) {
                int shortfall = 0;
                for (int j = i; j < billEntries.size(); j++) {
                    var tail = MaintenanceMath.parseEntry(billEntries.get(j));
                    if (tail.isPresent() && tail.get().material().equals(mat.name())) shortfall++;
                }
                boolean posted = maybePostShortfallContract(p, mat, "repairContractPostedFor");
                remaining.add(entryStr);
                for (int j = i + 1; j < billEntries.size(); j++) remaining.add(billEntries.get(j));
                return new RepairOutcome(restored, materials, remaining, mat.name(), shortfall, posted, droppedAltered);
            }
            block.setType(mat);
            restored++;
            materials.merge(mat.name(), 1, Integer::sum);
        }
        return new RepairOutcome(restored, materials, remaining, null, 0, false, droppedAltered);
    }

    private void completeProject(Map<String, Object> p) {
        p.put("state", "COMPLETE");
        String name = String.valueOf(p.get("faction-name"));
        if ("ROAD".equals(p.get("kind"))) {
            Map<String, Object> road = new LinkedHashMap<>();
            road.put("id", p.get("id"));
            road.put("faction-id", p.get("faction-id"));
            road.put("faction-name", name);
            road.put("blocks", p.get("blocks"));
            road.put("origin", p.get("origin"));
            road.put("material", BuildMaterials.styleFor(String.valueOf(p.get("gov"))).roadMaterial());
            road.put("unmaintainedDays", 0);
            road.put("decayStage", 0);
            road.put("state", "ACTIVE");
            town.roads.add(road);
            NpcEvents.roadCompleted(plugin, name, name + " completed a road (" + String.valueOf(p.get("blocks")).split(" ").length + " blocks)");
        } else if ("BRIDGE".equals(p.get("kind")) || "TUNNEL".equals(p.get("kind")) || "SUBWAY".equals(p.get("kind"))) {
            Map<String, Object> route = new LinkedHashMap<>();
            route.put("id", p.get("id"));
            route.put("mode", p.get("kind"));
            route.put("faction-id", p.get("faction-id"));
            route.put("faction-name", name);
            route.put("company-id", "");
            route.put("from", p.get("origin"));
            route.put("to", String.valueOf(p.getOrDefault("dest", "")));
            route.put("tollRate", -1.0);
            route.put("unmaintainedDays", 0);
            route.put("decayStage", 0);
            route.put("state", "ACTIVE");
            route.put("createdAt", System.currentTimeMillis());
            town.routes.add(route);
            Object replaces = p.get("replacesRoute");
            if (replaces != null) {
                for (Map<String, Object> old : town.routes) {
                    if (String.valueOf(old.get("id")).equals(String.valueOf(replaces))) old.put("state", "REPLACED");
                }
            }
            NpcEvents.roadCompleted(plugin, name, name + " completed a " + String.valueOf(p.get("kind")).toLowerCase()
                    + " route - it now carries caravans (tolls in /npc transport).");
        } else if ("SHIPBUILD".equals(p.get("kind"))) {
            Map<String, Object> ship = new LinkedHashMap<>();
            ship.put("id", UUID.randomUUID().toString());
            ship.put("name", String.valueOf(p.getOrDefault("shipName", "Ship")));
            ship.put("faction-id", p.get("faction-id"));
            ship.put("company-id", "");
            ship.put("routeId", String.valueOf(p.getOrDefault("routeId", "")));
            ship.put("capacity", ((Number) p.getOrDefault("capacity", 100)).intValue());
            ship.put("condition", 100);
            ship.put("state", "DOCKED");
            town.ships.add(ship);
            for (Map<String, Object> route : town.routes) {
                if (String.valueOf(route.get("id")).equals(String.valueOf(ship.get("routeId")))) route.put("state", "ACTIVE");
            }
            NpcEvents.projectCompleted(plugin, name, name + " launched the ship " + ship.get("name") + " - sea route open.");
        } else {
            // §52 (1.5.15): a completed house project mints its home units (TOWN-owned; the
            // daily property pass prices + lists them and forms investor positions from escrow).
            com.argutus.npcs.store.PropertyData.createUnits(town.propertyUnits, p);
            // §68 (1.5.34, S7): the completion line names the seat by its
            // derived name under the government it was built under.
            NpcEvents.projectCompleted(plugin, name, name + " completed "
                    + displayName(String.valueOf(p.get("template")), String.valueOf(p.getOrDefault("gov", ""))));
        }
    }

    public void cancelProject(Map<String, Object> p) {
        String mode = String.valueOf(p.getOrDefault("cancelMode", "stay"));
        if ("dismantle".equalsIgnoreCase(mode)) {
            Location origin = parseLoc(String.valueOf(p.get("origin")));
            boolean road = "ROAD".equals(p.get("kind")) || "BRIDGE".equals(p.get("kind"));
        boolean tunnel = "TUNNEL".equals(p.get("kind")) || "SUBWAY".equals(p.get("kind"));
        boolean shipbuild = "SHIPBUILD".equals(p.get("kind"));
            String[] blocks = String.valueOf(p.get("blocks")).split(" ");
            int placed = ((Number) p.get("placed")).intValue();
            if (origin != null) {
                for (int i = 0; i < Math.min(placed, blocks.length); i++) {
                    String[] parts = blocks[i].split(",");
                    Location t = road
                            ? new Location(origin.getWorld(), Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) + 1, Integer.parseInt(parts[2]))
                            : origin.clone().add(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                    Material want = Material.matchMaterial(parts[3]);
                    if (want != null && t.getBlock().getType() == want) t.getBlock().setType(Material.AIR);
                }
            }
        }
        p.put("state", "CANCELLED");
    }

    /** Daily road maintenance + decay (SPEC §20.3). */
    public void dailyRoads() {
        double moneyPerBlock = plugin.getConfig().getDouble("roads.maintenance-money-per-block-per-day", 0.02);
        int matPer = plugin.getConfig().getInt("roads.maintenance-material-per-blocks", 50);
        int decayDays = plugin.getConfig().getInt("roads.decay-days-per-stage", 7);
        for (Map<String, Object> road : town.roads) {
            if (!"ACTIVE".equals(road.get("state"))) continue;
            UUID factionId = UUID.fromString(String.valueOf(road.get("faction-id")));
            int len = String.valueOf(road.get("blocks")).split(" ").length;
            RoadPlanner.Maintenance m = RoadPlanner.maintenance(len, moneyPerBlock, matPer);
            boolean paid = factions.treasuryWithdraw(factionId, m.moneyPerDay());
            Inventory chest = chestInventoryAt(storeForFaction(factionId).getOrDefault("material", ""));
            Material roadMat = Material.matchMaterial(String.valueOf(road.get("material")));
            boolean materialOk = m.materialUnitsPerDay() <= 0 || roadMat == null || consume(chest, roadMat, m.materialUnitsPerDay());
            if (paid && materialOk) {
                road.put("unmaintainedDays", 0);
                continue;
            }
            if (paid) factions.treasuryDeposit(factionId, m.moneyPerDay()); // don't take money when materials failed
            int un = ((Number) road.getOrDefault("unmaintainedDays", 0)).intValue() + 1;
            road.put("unmaintainedDays", un);
            int stage = RoadPlanner.decayStage(un, decayDays);
            int oldStage = ((Number) road.getOrDefault("decayStage", 0)).intValue();
            if (stage != oldStage) {
                road.put("decayStage", stage);
                applyDecay(road, stage);
            }
            if (stage >= 3) road.put("state", "GONE");
        }
    }

    private void applyDecay(Map<String, Object> road, int stage) {
        Location origin = parseLoc(String.valueOf(road.get("origin")));
        if (origin == null) return;
        Material roadMat = Material.matchMaterial(String.valueOf(road.get("material")));
        Material to = switch (stage) {
            case 1 -> Material.GRAVEL;
            case 2 -> Material.DIRT_PATH;
            default -> Material.AIR;
        };
        for (String entry : String.valueOf(road.get("blocks")).split(" ")) {
            String[] parts = entry.split(",");
            Location t = new Location(origin.getWorld(), Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) + 1, Integer.parseInt(parts[2]));
            if (roadMat != null && (t.getBlock().getType() == roadMat || stage >= 2)) {
                if (stage < 3 || t.getBlock().getType() == roadMat || t.getBlock().getType() == Material.DIRT_PATH || t.getBlock().getType() == Material.GRAVEL) {
                    t.getBlock().setType(to);
                }
            }
        }
    }

    // ------------------------------------------------------------ v1.1 transport projects

    private Map<String, Object> baseProject(FactionsHook.FactionInfo f, String kind, Location origin) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", UUID.randomUUID().toString());
        p.put("kind", kind);
        p.put("faction-id", f.id().toString());
        p.put("faction-name", f.name());
        p.put("template", kind);
        p.put("gov", f.governmentId());
        p.put("origin", locRef(origin));
        p.put("placed", 0);
        p.put("state", "ACTIVE");
        p.put("cancelMode", "stay");
        p.put("contractPostedFor", "");
        p.put("createdAt", System.currentTimeMillis());
        return p;
    }

    /** Bridge (SPEC 24.6): deck at a fixed height with pylons down to the ground/waterbed. */
    public Map<String, Object> startBridge(FactionsHook.FactionInfo f, Location a, Location b, TransportMath.BridgeTier tier) {
        if (a == null || b == null || !a.getWorld().equals(b.getWorld())) return null;
        World w = a.getWorld();
        int deckY = Math.max(w.getHighestBlockYAt(a.getBlockX(), a.getBlockZ()),
                w.getHighestBlockYAt(b.getBlockX(), b.getBlockZ())) + 2;
        String deckMat = tier == TransportMath.BridgeTier.WOOD ? "OAK_PLANKS"
                : tier == TransportMath.BridgeTier.STONE ? "STONE_BRICKS" : "IRON_BLOCK";
        List<String> blocks = new ArrayList<>();
        int x = a.getBlockX(), z = a.getBlockZ();
        int steps = 0;
        Set<String> seen = new HashSet<>();
        while (true) {
            String key = x + "," + z;
            if (seen.add(key)) {
                blocks.add(x + "," + (deckY - 1) + "," + z + "," + deckMat);
                if (steps % Math.max(2, TransportMath.maxUnsupportedSpan(tier)) == 0) {
                    int gy = w.getHighestBlockYAt(x, z);
                    for (int y = gy; y < deckY - 1; y++) blocks.add(x + "," + (y - 1) + "," + z + ",STONE_BRICKS");
                }
            }
            if (x == b.getBlockX() && z == b.getBlockZ()) break;
            if (x != b.getBlockX()) x += Integer.signum(b.getBlockX() - x);
            else z += Integer.signum(b.getBlockZ() - z);
            if (++steps > 2000) break;
        }
        Map<String, Object> p = baseProject(f, "BRIDGE", a);
        p.put("blocks", String.join(" ", blocks));
        p.put("dest", locRef(b));
        town.projects.add(p);
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began a " + tier.name().toLowerCase() + " bridge (" + blocks.size() + " blocks)");
        return p;
    }

    /** Tunnel (SPEC 24.6): real excavation at a fixed depth; SUBWAY adds rails on the floor line. */
    public Map<String, Object> startTunnel(FactionsHook.FactionInfo f, Location a, Location b, boolean subway) {
        if (a == null || b == null || !a.getWorld().equals(b.getWorld())) return null;
        int floorY = Math.min(a.getBlockY(), b.getBlockY()) - 4;
        if (floorY < -50) floorY = -50;
        List<String> blocks = new ArrayList<>();
        int x = a.getBlockX(), z = a.getBlockZ();
        int steps = 0;
        Set<String> seen = new HashSet<>();
        String floorMat = BuildMaterials.styleFor(f.governmentId()).primaryMaterial();
        while (true) {
            String key = x + "," + z;
            if (seen.add(key)) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = 0; dy <= 2; dy++) {
                        blocks.add("R:" + (x + dx) + "," + (floorY + 1 + dy) + "," + z);
                    }
                    blocks.add(x + dx + "," + (floorY - 1) + "," + z + "," + floorMat);
                    if (subway && dx == 0) blocks.add(x + "," + (floorY - 1) + "," + z + ",RAIL");
                }
            }
            if (x == b.getBlockX() && z == b.getBlockZ()) break;
            if (x != b.getBlockX()) x += Integer.signum(b.getBlockX() - x);
            else z += Integer.signum(b.getBlockZ() - z);
            if (++steps > 1200) break;
        }
        Map<String, Object> p = baseProject(f, subway ? "SUBWAY" : "TUNNEL", a);
        p.put("blocks", String.join(" ", blocks));
        p.put("dest", locRef(b));
        p.put("spoil", 0);
        town.projects.add(p);
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began digging a " + (subway ? "subway" : "tunnel")
                + " (" + blocks.size() + " steps of work)");
        return p;
    }

    /** Ship commissioning (SPEC ports & ships): an abstract build at a port consuming its bill from storage. */
    public Map<String, Object> startShipBuild(FactionsHook.FactionInfo f, Location port, String routeId, String shipName, int capacityTier) {
        Map<String, Integer> bill = ShipMath.shipBill(capacityTier);
        int capacity = ShipMath.shipCapacity(capacityTier);
        List<String> entries = new ArrayList<>();
        bill.forEach((mat, qty) -> { for (int i = 0; i < qty; i++) entries.add("C:" + mat); });
        Map<String, Object> p = baseProject(f, "SHIPBUILD", port);
        p.put("blocks", String.join(" ", entries));
        p.put("routeId", routeId);
        p.put("shipName", shipName);
        p.put("capacity", capacity);
        town.projects.add(p);
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " laid down a ship: " + shipName + " (bill " + entries.size() + " materials)");
        return p;
    }

    /** Create a sea route record between two ports (the ship itself is commissioned separately). */
    public Map<String, Object> createSeaRoute(FactionsHook.FactionInfo f, Location a, Location b) {
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("id", UUID.randomUUID().toString());
        route.put("mode", "SHIP");
        route.put("faction-id", f.id().toString());
        route.put("faction-name", f.name());
        route.put("company-id", "");
        route.put("from", locRef(a));
        route.put("to", locRef(b));
        route.put("tollRate", -1.0);
        route.put("unmaintainedDays", 0);
        route.put("decayStage", 0);
        route.put("state", "NEEDS_SHIP");
        route.put("createdAt", System.currentTimeMillis());
        town.routes.add(route);
        return route;
    }

    /** Daily upkeep for routes (bridges/tunnels/subways/ships): money-only, ladder-scaled (SPEC 24.6). */
    public void dailyRoutes() {
        double base = plugin.getConfig().getDouble("roads.maintenance-money-per-block-per-day", 0.02) * 100.0;
        for (Map<String, Object> route : town.routes) {
            if (!"ACTIVE".equals(route.get("state"))) continue;
            TransportMath.Mode mode;
            try { mode = TransportMath.Mode.valueOf(String.valueOf(route.get("mode"))); }
            catch (Exception e) { continue; }
            double cost = base * TransportMath.maintenanceMultiplier(mode);
            UUID factionId = UUID.fromString(String.valueOf(route.get("faction-id")));
            if (factions.treasuryWithdraw(factionId, cost)) {
                route.put("unmaintainedDays", 0);
                continue;
            }
            int un = ((Number) route.getOrDefault("unmaintainedDays", 0)).intValue() + 1;
            route.put("unmaintainedDays", un);
            int stage = RoadPlanner.decayStage(un, plugin.getConfig().getInt("roads.decay-days-per-stage", 7));
            route.put("decayStage", stage);
            if (stage >= 3) route.put("state", "GONE");
        }
        // Ship hulls wear at sea: condition drifts down, repaired from port storage by builders' upkeep.
        for (Map<String, Object> ship : town.ships) {
            int cond = ((Number) ship.getOrDefault("condition", 100)).intValue();
            ship.put("condition", Math.max(10, cond - 1));
        }
    }
}
