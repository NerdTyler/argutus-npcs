package com.argutus.npcs.build;

import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.CoreHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.BuildMaterials;
import com.argutus.npcs.logic.DeliveryMath;
import com.argutus.npcs.logic.LocRef;
import com.argutus.npcs.logic.ShipMath;
import com.argutus.npcs.logic.TransportMath;
import com.argutus.npcs.logic.PopulationTiers;
import com.argutus.npcs.logic.RoadPlanner;
import com.argutus.npcs.logic.Templates;
import com.argutus.npcs.logic.TownPlanner;
import com.argutus.npcs.store.TownStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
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
    private final SitePrep sitePrep;
    private final Map<String, Long> nextPlaceAt = new HashMap<>();

    public BuildEngine(JavaPlugin plugin, TownStore town, FactionsHook factions, CompaniesHook companies,
                       CoreHook core, java.util.function.Function<UUID, Boolean> terraformToggle) {
        this.plugin = plugin;
        this.town = town;
        this.factions = factions;
        this.companies = companies;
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
        return n;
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

    /** Auto-start the next planner project when tier + plot + a builder/member presence allow. */
    public void checkAutoStart(FactionsHook.FactionInfo f, PopulationTiers.Tier tier, Set<String> industries) {
        if (f == null || tier == null || tier == PopulationTiers.Tier.NONE) return;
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
            queue = TownPlanner.buildQueue(tier, f.governmentId(), f.doctrineId(), industries, chestTotals(inv));
            // subtract already-completed templates (multiset)
            List<TownPlanner.Project> remaining = new ArrayList<>();
            Map<String, Integer> doneCounts = new HashMap<>();
            for (TownPlanner.Project p : queue) {
                int done = doneCounts.computeIfAbsent(p.template(), t -> completedCount(f.id(), t));
                if (done > 0) { doneCounts.put(p.template(), done - 1); continue; }
                remaining.add(p);
            }
            if (remaining.isEmpty()) return;
            queue = remaining.subList(0, 1);
        }
        TownPlanner.Project next = queue.get(0);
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
        if (f == null || tier == null || tier == PopulationTiers.Tier.NONE || storeKey == null || townId == null) return;
        if (activeProjectForTown(townId) != null) return;
        if ("anarchist".equalsIgnoreCase(f.governmentId())) return;
        Map<String, String> store = town.storeFor(storeKey);
        String plotRef = store.getOrDefault("plot", "");
        if (!LocRef.valid(plotRef)) return;
        Inventory inv = chestInventoryAt(store.getOrDefault("material", ""));
        List<TownPlanner.Project> queue = TownPlanner.buildQueue(tier, f.governmentId(), f.doctrineId(), industries, chestTotals(inv));
        List<TownPlanner.Project> remaining = new ArrayList<>();
        Map<String, Integer> doneCounts = new HashMap<>();
        for (TownPlanner.Project p : queue) {
            int done = doneCounts.computeIfAbsent(p.template(), t -> completedCountForTown(townId, t));
            if (done > 0) { doneCounts.put(p.template(), done - 1); continue; }
            remaining.add(p);
        }
        if (remaining.isEmpty()) return;
        TownPlanner.Project next = remaining.get(0);
        Location plot = parseLoc(plotRef);
        if (plot == null) return;
        int idx = 0;
        for (Map<String, Object> p : town.projects) if (townId.equals(String.valueOf(p.get("town-id")))) idx++;
        int ox = plot.getBlockX() + (idx % 4) * 11;
        int oz = plot.getBlockZ() + (idx / 4) * 11;
        Location origin = new Location(plot.getWorld(), ox, plot.getWorld().getHighestBlockYAt(ox, oz), oz);
        startProject(f, next.template(), origin, store.getOrDefault("cancelMode", "stay"), storeKey, townId);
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
    public Map<String, Object> startProject(FactionsHook.FactionInfo f, String template, Location origin, String cancelMode,
                                            String storeKey, String townId) {
        List<String> layout = Templates.layout(template, f.governmentId());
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
        p.put("gov", f.governmentId());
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
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began building " + template.replace('_', ' ')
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
        int placed = ((Number) p.get("placed")).intValue();
        if (placed >= blocks.length) { completeProject(p); return false; }
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null) { p.put("state", "CANCELLED"); return false; }
        return placeOne(p, blocks, origin, intervalMs, now);
    }

    /**
     * §37 (1.5.2): the remote build step — the daily away-work pass
     * advancing an ACTIVE project whose builders nobody watched.
     * Same placement core as the live step (real stock drawn from
     * the project's own store via storeForProject, stock-out
     * pauses, obstructed entries skipped permanently, SitePrep
     * untouched — prep runs at project start, never per step), but
     * WITHOUT the presence and rate gates: the budget is the gate.
     * Places at most maxBlocks blocks and returns how many were
     * placed. An unparseable origin (world gone) skips silently —
     * the project simply waits for the next cycle.
     */
    public int remoteStepProject(Map<String, Object> p, int maxBlocks) {
        if (maxBlocks <= 0 || !"ACTIVE".equals(p.get("state"))) return 0;
        String[] blocks = String.valueOf(p.get("blocks")).split(" ");
        int placed = ((Number) p.get("placed")).intValue();
        if (placed >= blocks.length) { completeProject(p); return 0; }
        Location origin = parseLoc(String.valueOf(p.get("origin")));
        if (origin == null) return 0;
        int perHour = plugin.getConfig().getInt("building.blocks-per-hour", 120);
        long intervalMs = Math.max(500L, (long) (3_600_000.0 / Math.max(1, perHour)));
        int done = 0;
        while (done < maxBlocks && "ACTIVE".equals(p.get("state"))) {
            if (!placeOne(p, blocks, origin, intervalMs, System.currentTimeMillis())) break;
            done++;
        }
        return done;
    }

    /** Place/consume the next unit of work on a project (shared by the live step and the §37 remote step). */
    private boolean placeOne(Map<String, Object> p, String[] blocks, Location origin, long intervalMs, long now) {
        String id = String.valueOf(p.get("id"));
        int placed = ((Number) p.get("placed")).intValue();
        boolean road = "ROAD".equals(p.get("kind")) || "BRIDGE".equals(p.get("kind"));
        boolean tunnel = "TUNNEL".equals(p.get("kind")) || "SUBWAY".equals(p.get("kind"));
        boolean shipbuild = "SHIPBUILD".equals(p.get("kind"));
        // Find the next placeable entry; entries that are obstructed are skipped permanently
        // (conservative: never replace an existing block).
        while (placed < blocks.length) {
            String entry = blocks[placed];
            if (shipbuild) {
                // Consume-only entry "C:MATERIAL": the ship is an abstract built asset at the port.
                Material want = Material.matchMaterial(entry.substring(2));
                if (want == null) { placed++; continue; }
                UUID fid2 = UUID.fromString(String.valueOf(p.get("faction-id")));
                Inventory chest2 = chestInventoryAt(storeForProject(p, fid2).getOrDefault("material", ""));
                if (!consume(chest2, want, 1)) {
                    maybePostShortfallContract(p, want);
                    p.put("placed", placed);
                    return false;
                }
                placed++;
                p.put("placed", placed);
                nextPlaceAt.put(id, now + intervalMs);
                if (placed >= blocks.length) completeProject(p);
                return true;
            }
            if (tunnel && entry.startsWith("R:")) {
                // Excavation entry "R:x,y,z": clear the block (never bedrock); lava/water stops the dig.
                String[] rp = entry.substring(2).split(",");
                Location target = new Location(origin.getWorld(),
                        Integer.parseInt(rp[0]), Integer.parseInt(rp[1]), Integer.parseInt(rp[2]));
                Material existing = target.getBlock().getType();
                if (existing == Material.LAVA || existing == Material.WATER) {
                    p.put("state", "BLOCKED");
                    p.put("placed", placed);
                    NpcEvents.emit(plugin, "project", String.valueOf(p.get("faction-name")), "",
                            String.valueOf(p.get("faction-name")) + " tunnel dig STOPPED: hit "
                                    + existing.name().toLowerCase() + " - engineers report and hold (SPEC transport).");
                    return false;
                }
                if (existing != Material.BEDROCK && existing != Material.AIR && existing != Material.CAVE_AIR) {
                    target.getBlock().setType(Material.AIR);
                    int spoil = ((Number) p.getOrDefault("spoil", 0)).intValue() + 1;
                    p.put("spoil", spoil);
                    if (spoil % 4 == 0) { // spoil is hauled to the material chest (TransportMath.tunnelSpoil ratio)
                        UUID fid3 = UUID.fromString(String.valueOf(p.get("faction-id")));
                        Inventory chest3 = chestInventoryAt(storeForProject(p, fid3).getOrDefault("material", ""));
                        if (chest3 != null) chest3.addItem(new ItemStack(Material.COBBLESTONE, 1));
                    }
                }
                placed++;
                p.put("placed", placed);
                nextPlaceAt.put(id, now + intervalMs);
                if (placed >= blocks.length) completeProject(p);
                return true;
            }
            String[] parts = entry.split(",");
            int dx = Integer.parseInt(parts[0]), dy = Integer.parseInt(parts[1]), dz = Integer.parseInt(parts[2]);
            Material mat = Material.matchMaterial(parts[3]);
            if (mat == null) { placed++; continue; }
            Location target = (road || tunnel)
                    ? new Location(origin.getWorld(), dx, dy + 1, dz)
                    : origin.clone().add(dx, dy, dz);
            Block block = target.getBlock();
            if (!REPLACEABLE.contains(block.getType())) { placed++; continue; }
            UUID factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
            Inventory chest = chestInventoryAt(storeForProject(p, factionId).getOrDefault("material", ""));
            if (!consume(chest, mat, 1)) {
                maybePostShortfallContract(p, mat);
                p.put("placed", placed);
                return false;
            }
            block.setType(mat);
            placed++;
            p.put("placed", placed);
            nextPlaceAt.put(id, now + intervalMs);
            if (placed >= blocks.length) completeProject(p);
            return true;
        }
        p.put("placed", placed);
        completeProject(p);
        return false;
    }

    private void maybePostShortfallContract(Map<String, Object> p, Material mat) {
        if (companies == null || !companies.available()) return;
        String already = String.valueOf(p.getOrDefault("contractPostedFor", ""));
        if (already.equals(mat.name())) return;
        UUID factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
        FactionsHook.FactionInfo f = factions.byId(factionId);
        if (f == null) return;
        int qty = 64;
        double reward = DeliveryMath.contractPrice(qty * 2.0, 1);
        if (!factions.treasuryWithdraw(factionId, reward)) return;
        UUID ct = companies.postDeliveryContract("FACTION", factionId, f.name(), f.governmentId(),
                mat.name(), qty, "Town project supply: " + p.get("template"), reward, 72);
        if (ct == null) {
            factions.treasuryDeposit(factionId, reward); // refund escrow on failure
            return;
        }
        p.put("contractPostedFor", mat.name());
        plugin.getLogger().info("Posted supply contract " + ct + " for " + mat.name() + " x" + qty + " (" + f.name() + ")");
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
            NpcEvents.projectCompleted(plugin, name, name + " completed " + String.valueOf(p.get("template")).replace('_', ' '));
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
