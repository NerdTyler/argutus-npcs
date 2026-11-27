package com.argutus.npcs.build;

import com.argutus.npcs.hook.CompaniesHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.hook.NpcEvents;
import com.argutus.npcs.logic.BuildMaterials;
import com.argutus.npcs.logic.DeliveryMath;
import com.argutus.npcs.logic.LocRef;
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
 * existing block — so player builds are untouchable even without
 * access to ArgutusCore's placed-block tracker (which exposes no
 * public API; named gap, SPEC §19.4).
 */
public final class BuildEngine {
    private static final Set<Material> REPLACEABLE = Set.of(Material.AIR, Material.CAVE_AIR, Material.SHORT_GRASS,
            Material.TALL_GRASS, Material.FERN, Material.LARGE_FERN, Material.SNOW, Material.DEAD_BUSH,
            Material.DANDELION, Material.POPPY, Material.OXEYE_DAISY, Material.AZURE_BLUET);

    private final JavaPlugin plugin;
    private final TownStore town;
    private final FactionsHook factions;
    private final CompaniesHook companies;
    private final Map<String, Long> nextPlaceAt = new HashMap<>();

    public BuildEngine(JavaPlugin plugin, TownStore town, FactionsHook factions, CompaniesHook companies) {
        this.plugin = plugin;
        this.town = town;
        this.factions = factions;
        this.companies = companies;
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

    public Map<String, Object> startProject(FactionsHook.FactionInfo f, String template, Location origin, String cancelMode) {
        List<String> layout = Templates.layout(template, f.governmentId());
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", UUID.randomUUID().toString());
        p.put("kind", "BUILDING");
        p.put("faction-id", f.id().toString());
        p.put("faction-name", f.name());
        p.put("template", template);
        p.put("gov", f.governmentId());
        p.put("origin", locRef(origin));
        p.put("blocks", String.join(" ", layout));
        p.put("placed", 0);
        p.put("state", "ACTIVE");
        p.put("cancelMode", cancelMode == null ? "stay" : cancelMode);
        p.put("contractPostedFor", "");
        p.put("createdAt", System.currentTimeMillis());
        town.projects.add(p);
        NpcEvents.projectStarted(plugin, f.name(), f.name() + " began building " + template.replace('_', ' ')
                + " (" + layout.size() + " blocks, " + f.governmentId() + " style)");
        plugin.getLogger().info("Build project started: " + template + " for " + f.name() + " at " + locRef(origin));
        return p;
    }

    /** Build a road project from A to B (surface-following, L-path). Returns the project or null. */
    public Map<String, Object> startRoad(FactionsHook.FactionInfo f, Location a, Location b) {
        if (a == null || b == null || !a.getWorld().equals(b.getWorld())) return null;
        BuildMaterials.Style style = BuildMaterials.styleFor(f.governmentId());
        List<String> blocks = new ArrayList<>();
        World w = a.getWorld();
        int x = a.getBlockX(), z = a.getBlockZ();
        int width = Math.max(1, style.roadWidth());
        Set<String> seen = new HashSet<>();
        while (x != b.getBlockX() || z != b.getBlockZ()) {
            for (int o = 0; o < width; o++) {
                int px = x, pz = z + o;
                int y = w.getHighestBlockYAt(px, pz);
                String key = px + "," + pz;
                if (seen.add(key)) blocks.add(px + "," + y + "," + pz + "," + style.roadMaterial());
            }
            if (x != b.getBlockX()) x += Integer.signum(b.getBlockX() - x);
            else z += Integer.signum(b.getBlockZ() - z);
            if (blocks.size() > 4000) break; // safety cap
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
        boolean road = "ROAD".equals(p.get("kind"));
        // Find the next placeable entry; entries that are obstructed are skipped permanently
        // (conservative: never replace an existing block).
        while (placed < blocks.length) {
            String[] parts = blocks[placed].split(",");
            int dx = Integer.parseInt(parts[0]), dy = Integer.parseInt(parts[1]), dz = Integer.parseInt(parts[2]);
            Material mat = Material.matchMaterial(parts[3]);
            if (mat == null) { placed++; continue; }
            Location target = road
                    ? new Location(origin.getWorld(), dx, dy + 1, dz)
                    : origin.clone().add(dx, dy, dz);
            Block block = target.getBlock();
            if (!REPLACEABLE.contains(block.getType())) { placed++; continue; }
            UUID factionId = UUID.fromString(String.valueOf(p.get("faction-id")));
            Inventory chest = chestInventoryAt(storeForFaction(factionId).getOrDefault("material", ""));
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
        } else {
            NpcEvents.projectCompleted(plugin, name, name + " completed " + String.valueOf(p.get("template")).replace('_', ' '));
        }
    }

    public void cancelProject(Map<String, Object> p) {
        String mode = String.valueOf(p.getOrDefault("cancelMode", "stay"));
        if ("dismantle".equalsIgnoreCase(mode)) {
            Location origin = parseLoc(String.valueOf(p.get("origin")));
            boolean road = "ROAD".equals(p.get("kind"));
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
}
