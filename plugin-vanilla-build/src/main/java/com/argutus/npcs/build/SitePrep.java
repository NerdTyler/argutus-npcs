package com.argutus.npcs.build;

import com.argutus.npcs.hook.CoreHook;
import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.Templates;
import com.argutus.npcs.logic.TerraformMath;
import com.argutus.npcs.store.TownStore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * §35 (1.4.3) — Director SITE PREP runtime. When the town planner
 * starts a building or road project, prep may fell trees standing
 * in the plot and level the terrain SLIGHTLY toward the plot grade,
 * inside the faction's OWN claims only. Every block decision goes
 * through TerraformMath's three-layer protection (Core placed-block
 * registry + seed-diff oracle + the tree rule, on top of the
 * natural-materials whitelist and the ±cap) — any doubt protects
 * the block, and with no protection layer available prep disables
 * itself and logs why.
 *
 * Felled logs (and cut earth, tunnel-spoil precedent) route to the
 * faction material chest when one is designated; logs that don't
 * fit drop at the stump, earth that doesn't fit vanishes, leaves
 * vanish (config). Fill is dirt/stone only, placed from the ground
 * up into air or vegetation — never into a solid block, never
 * floating.
 */
public final class SitePrep {

    /** Vegetation the ground scan looks through — §70 (1.5.34) hoisted the set to TerraformMath.VEGETATION (one definition, shared with the build step). */
    private static final Set<String> VEGETATION = TerraformMath.VEGETATION;

    private final JavaPlugin plugin;
    private final Logger logger;
    private final TownStore town;
    private final FactionsHook factions;
    private final CoreHook core;
    private final NaturalTerrainOracle oracle;
    private final Function<UUID, Boolean> terraformToggle;
    private final Set<String> loggedBlocks = new HashSet<>();

    public SitePrep(JavaPlugin plugin, TownStore town, FactionsHook factions, CoreHook core,
                    Function<UUID, Boolean> terraformToggle) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
        this.town = town;
        this.factions = factions;
        this.core = core;
        this.oracle = new SeedDiffOracle(plugin);
        this.terraformToggle = terraformToggle;
    }

    // ------------------------------------------------------------ config

    private boolean masterOn() { return plugin.getConfig().getBoolean("director.terraform.enabled", true); }
    private int cap() { return Math.max(0, plugin.getConfig().getInt("director.terraform.max-height-delta", 3)); }
    private boolean registryWanted() { return plugin.getConfig().getBoolean("director.terraform.registry-check", true); }
    private boolean seedWanted() { return plugin.getConfig().getBoolean("director.terraform.seed-check", true); }
    private boolean clearLeaves() { return plugin.getConfig().getBoolean("director.terraform.clear-leaves", true); }
    private int maxBlocks() { return Math.max(16, plugin.getConfig().getInt("director.terraform.max-blocks-per-prep", 2048)); }
    private int roadMaxColumns() { return Math.max(16, plugin.getConfig().getInt("director.terraform.road-max-columns", 512)); }

    private Material fillMaterial() {
        String name = plugin.getConfig().getString("director.terraform.fill-material", "DIRT");
        Material m = name == null ? null : Material.matchMaterial(name.trim().toUpperCase());
        return (m == Material.DIRT || m == Material.STONE) ? m : Material.DIRT; // dirt/stone only, by the ruling
    }

    private Set<String> whitelist() {
        List<String> configured = plugin.getConfig().getStringList("director.terraform.whitelist");
        if (configured == null || configured.isEmpty()) return TerraformMath.DEFAULT_WHITELIST;
        Set<String> out = new HashSet<>();
        for (String s : configured) if (s != null && !s.isBlank()) out.add(s.trim().toUpperCase());
        return out.isEmpty() ? TerraformMath.DEFAULT_WHITELIST : out;
    }

    // ------------------------------------------------------------ gate

    /** Per-prep working state: protection layers, budget, haulage, claim cache. */
    private final class Ctx {
        final UUID factionId;
        final World world;
        final boolean registryActive;
        final boolean seedActive;
        final Set<String> whitelist;
        final int cap;
        final Map<String, Boolean> claimCache = new HashMap<>();
        final Map<String, Integer> haul = new HashMap<>();   // material name -> count for the material chest
        int changed = 0;
        boolean budgetHit = false;

        Ctx(UUID factionId, World world, boolean registryActive, boolean seedActive, Set<String> whitelist, int cap) {
            this.factionId = factionId;
            this.world = world;
            this.registryActive = registryActive;
            this.seedActive = seedActive;
            this.whitelist = whitelist;
            this.cap = cap;
        }

        /** §36: spoil haul store override — a town project's haul routes to the TOWN material chest. */
        String storeKey;

        boolean budgetLeft() {
            if (changed >= maxBlocks()) { budgetHit = true; return false; }
            return true;
        }

        boolean inOwnClaim(int x, int z) {
            String key = (x >> 4) + "," + (z >> 4);
            return claimCache.computeIfAbsent(key, k -> {
                FactionsHook.FactionInfo owner = factions.claimOwnerAt(new Location(world, x, 64, z));
                return owner != null && factionId.equals(owner.id());
            });
        }

        TerraformMath.BlockFacts facts(int x, int y, int z) {
            Block b = world.getBlockAt(x, y, z);
            TerraformMath.Seed seed = TerraformMath.Seed.UNKNOWN;
            if (seedActive) {
                seed = switch (oracle.verdict(world, x, y, z)) {
                    case NATURAL -> TerraformMath.Seed.NATURAL;
                    case DIFFERS -> TerraformMath.Seed.DIFFERS;
                    case UNKNOWN -> TerraformMath.Seed.UNKNOWN;
                };
            }
            return new TerraformMath.BlockFacts(
                    b.getType().name(),
                    b.getState() instanceof TileState,
                    inOwnClaim(x, z),
                    registryActive && core.isPlayerPlaced(world.getName(), x, y, z),
                    seed);
        }
    }

    /**
     * Evaluate the prep gate for one faction + world. Returns a Ctx
     * when prep may run, null when it may not (logging the reason
     * once per faction+reason).
     */
    private Ctx gate(FactionsHook.FactionInfo f, World world) {
        boolean toggle = terraformToggle == null || terraformToggle.apply(f.id());
        boolean registryActive = registryWanted() && core != null && core.available();
        boolean seedActive = seedWanted() && oracle.available(world);
        String reason = TerraformMath.prepDisabledReason(masterOn(), toggle, registryActive, seedActive);
        if (reason == null && !factions.available()) reason = "FACTIONS_HOOK_DOWN";
        if (reason != null) {
            if (loggedBlocks.add(f.id() + "|" + reason)) {
                logger.info("Site prep (§35) inactive for " + f.name() + ": " + reason
                        + (reason.equals("NO_PROTECTION_LAYER")
                           ? " - no protection layer available (registry and seed-diff both off/unavailable); protection is not optional, so prep stands down."
                           : ""));
            }
            return null;
        }
        return new Ctx(f.id(), world, registryActive, seedActive, whitelist(), cap());
    }

    // ------------------------------------------------------------ survey

    private record Scan(int groundTopY, boolean liquid, int aboveTopY) {}

    /**
     * Find a column's natural ground top: scan down from the heightmap
     * through air, leaves, logs and vegetation; the first other block
     * is the ground candidate (or liquid).
     */
    private Scan scan(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z);
        int aboveTop = y;
        while (y > w.getMinHeight()) {
            Block b = w.getBlockAt(x, y, z);
            Material t = b.getType();
            if (t == Material.AIR || t == Material.CAVE_AIR || t == Material.VOID_AIR) { y--; continue; }
            String name = t.name();
            if (TerraformMath.isLog(name) || TerraformMath.isLeaves(name) || VEGETATION.contains(name)) { y--; continue; }
            boolean liquid = t == Material.WATER || t == Material.LAVA;
            return new Scan(y, liquid, aboveTop);
        }
        return new Scan(y, false, aboveTop);
    }

    /** Build the TerraformMath survey for one column (ground block + cap-deep stack). */
    private TerraformMath.ColumnSurvey survey(Ctx ctx, int x, int z, Scan scan) {
        List<TerraformMath.ColumnBlock> stack = new ArrayList<>();
        for (int y = scan.groundTopY(); y >= scan.groundTopY() - ctx.cap && y >= ctx.world.getMinHeight(); y--) {
            stack.add(new TerraformMath.ColumnBlock(y, ctx.facts(x, y, z)));
        }
        return new TerraformMath.ColumnSurvey(x, z, scan.groundTopY(), scan.liquid(), stack);
    }

    // ------------------------------------------------------------ trees

    /**
     * Fell one tree whose trunk base stands at (bx, baseY, bz) — the
     * base must already have passed the tree rule. Flood-fills
     * connected logs (26-neighbourhood); every candidate log must
     * individually pass the removal predicate, and a rejected log is
     * neither removed nor traversed. Leaves around removed logs are
     * cleared per config. Returns logs felled.
     */
    private int fellTree(Ctx ctx, int bx, int by, int bz) {
        World w = ctx.world;
        List<int[]> logs = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{bx, by, bz});
        seen.add(packPos(bx, by, bz));
        while (!queue.isEmpty() && logs.size() < 600) {
            int[] cur = queue.poll();
            Block b = w.getBlockAt(cur[0], cur[1], cur[2]);
            if (!TerraformMath.isLog(b.getType().name())) continue;
            if (TerraformMath.removalRejection(ctx.facts(cur[0], cur[1], cur[2]),
                    ctx.whitelist, ctx.registryActive, ctx.seedActive) != null) continue;
            logs.add(cur);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                int[] next = {cur[0] + dx, cur[1] + dy, cur[2] + dz};
                if (seen.add(packPos(next[0], next[1], next[2]))) queue.add(next);
            }
        }
        int felled = 0;
        List<int[]> removed = new ArrayList<>();
        for (int[] pos : logs) {
            if (!ctx.budgetLeft()) break;
            Block b = w.getBlockAt(pos[0], pos[1], pos[2]);
            Material t = b.getType();
            if (!TerraformMath.isLog(t.name())) continue;
            b.setType(Material.AIR);
            ctx.haul.merge(t.name(), 1, Integer::sum);
            ctx.changed++;
            felled++;
            removed.add(pos);
        }
        if (clearLeaves() && felled > 0) {
            Set<Long> leafSeen = new HashSet<>();
            for (int[] pos : removed) {
                for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                    int lx = pos[0] + dx, ly = pos[1] + dy, lz = pos[2] + dz;
                    if (!leafSeen.add(packPos(lx, ly, lz))) continue;
                    if (!ctx.budgetLeft()) break;
                    Block lb = w.getBlockAt(lx, ly, lz);
                    if (!TerraformMath.isLeaves(lb.getType().name())) continue;
                    if (TerraformMath.removalRejection(ctx.facts(lx, ly, lz),
                            ctx.whitelist, ctx.registryActive, ctx.seedActive) != null) continue;
                    lb.setType(Material.AIR);   // leaves vanish: no drops, by the ruling's default
                    ctx.changed++;
                }
            }
        }
        return felled;
    }

    private static long packPos(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFFL);
    }

    /** Fell every clearable tree whose trunk base stands in the given columns. Returns total logs felled. */
    private int fellTreesIn(Ctx ctx, List<int[]> columns, Map<String, Scan> scans) {
        int logs = 0;
        for (int[] col : columns) {
            if (!ctx.budgetLeft()) break;
            Scan scan = scans.get(col[0] + "," + col[1]);
            if (scan == null || scan.liquid()) continue;
            int baseY = scan.groundTopY() + 1;
            if (baseY > scan.aboveTopY()) continue;
            Block base = ctx.world.getBlockAt(col[0], baseY, col[1]);
            if (!TerraformMath.isLog(base.getType().name())) continue;
            TerraformMath.BlockFacts baseFacts = ctx.facts(col[0], baseY, col[1]);
            TerraformMath.BlockFacts groundFacts = ctx.facts(col[0], scan.groundTopY(), col[1]);
            if (!TerraformMath.treeClearable(baseFacts, groundFacts, ctx.whitelist, ctx.registryActive, ctx.seedActive)) continue;
            logs += fellTree(ctx, col[0], baseY, col[1]);
        }
        return logs;
    }

    // ------------------------------------------------------------ levelling

    /** Apply one column's plan: removals top-first (spoil to haul), fill from the ground up. */
    private void applyPlan(Ctx ctx, TerraformMath.ColumnSurvey survey, TerraformMath.ColumnPlan plan) {
        World w = ctx.world;
        for (int y : plan.removeYs()) {
            if (!ctx.budgetLeft()) return;
            Block b = w.getBlockAt(survey.x(), y, survey.z());
            Material t = b.getType();
            if (t == Material.AIR) continue;
            b.setType(Material.AIR);
            if (!TerraformMath.isLeaves(t.name())) ctx.haul.merge(t.name(), 1, Integer::sum);
            ctx.changed++;
        }
        if (plan.fillToY() >= 0) {
            Material fill = fillMaterial();
            for (int y = survey.groundTopY() + 1; y <= plan.fillToY(); y++) {
                if (!ctx.budgetLeft()) return;
                Block b = w.getBlockAt(survey.x(), y, survey.z());
                Material t = b.getType();
                // Fill only into air or vegetation, directly on what is
                // below (the loop starts on the ground itself): never
                // floating, never replacing a solid block.
                if (t != Material.AIR && t != Material.CAVE_AIR && !VEGETATION.contains(t.name())) return;
                b.setType(fill);
                ctx.changed++;
            }
        }
    }

    /** Route the haul (felled logs + cut earth) to the faction material chest; log overflow drops at the stump. */
    private void routeHaul(Ctx ctx, Location dropAt) {
        if (ctx.haul.isEmpty()) return;
        Map<String, String> store = town.storeFor(ctx.storeKey != null ? ctx.storeKey : "FACTION:" + ctx.factionId);
        Inventory chest = BuildEngine.chestInventoryAt(store.getOrDefault("material", ""));
        ctx.haul.forEach((name, count) -> {
            Material mat = Material.matchMaterial(name);
            if (mat == null || count <= 0) return;
            int left = count;
            if (chest != null) {
                var overflow = chest.addItem(new ItemStack(mat, count));
                left = overflow.values().stream().mapToInt(ItemStack::getAmount).sum();
            }
            if (left > 0 && TerraformMath.isLog(name) && dropAt != null) {
                ctx.world.dropItemNaturally(dropAt, new ItemStack(mat, left)); // logs are worth dropping; earth vanishes
            }
        });
    }

    // ------------------------------------------------------------ §70 per-step foliage gate (1.5.34)

    /** §70.3: the terraform master switch + the faction's own toggle — a faction that turned prep off gets pending foliage, not a builder who fells against orders. */
    public boolean terraformOn(FactionsHook.FactionInfo f) {
        if (f == null || !masterOn()) return false;
        return terraformToggle == null || terraformToggle.apply(f.id());
    }

    /**
     * §70.3 → §70.12 (1.5.38): the STEP's protection layer is the
     * placed-block REGISTRY alone. The seed-diff oracle cannot judge
     * grown or leaning trees (it answers DIFFERS/UNKNOWN for them),
     * which pended plain natural trees forever — the registry record
     * is the step's natural-vs-placed evidence, and without it the
     * step clears nothing (protection is not optional). Prep itself
     * keeps all three layers (see gate()).
     */
    public boolean protectionReady(FactionsHook.FactionInfo f, World world) {
        if (f == null || world == null) return false;
        return registryWanted() && core != null && core.available();
    }

    /**
     * §70.3 → §70.12 (1.5.38): the step's per-cell foliage verdict —
     * TerraformMath.stepFoliageRejection: RECORD-based, no seed
     * layer. Null = the cell may be cleared; any non-null reason
     * (including NO_PROTECTION_LAYER when the gate stands down or
     * the registry is inactive) means the entry pends as held,
     * never a halt.
     */
    public String foliageRejection(FactionsHook.FactionInfo f, World world, int x, int y, int z) {
        Ctx ctx = gate(f, world);
        if (ctx == null) return "NO_PROTECTION_LAYER";
        return TerraformMath.stepFoliageRejection(ctx.facts(x, y, z), ctx.whitelist, ctx.registryActive);
    }

    /** §70.12: the outcome of a whole-tree fell attempt at a build step. */
    public enum FellOutcome { FELLED, NOT_A_TREE, PROTECTED }

    /** §70.12: what a fell did — outcome, the protection reason when PROTECTED, felled log count. */
    public record FellResult(FellOutcome outcome, String reason, int logsFelled) {}

    /**
     * §70.12 (1.5.38): fell the tree intersecting a build-step cell,
     * WHOLE — trunk plus connected canopy — under TreeFellMath's
     * plan over a live survey. The harvest (logs + the leaves'
     * natural drops: saplings/sticks/apples) rides the haul rail
     * into the project material chest; overflow drops at the cell.
     * PROTECTED (a recorded trunk base, a recorded log, the gate
     * down) clears NOTHING — the caller pends the entry HELD.
     */
    public FellResult fellTreeForStep(FactionsHook.FactionInfo f, World world, int x, int y, int z,
                                      Inventory chest, Location dropAt) {
        Block start = world.getBlockAt(x, y, z);
        String startMat = start.getType().name();
        if (!TerraformMath.isLog(startMat) && !TerraformMath.isLeaves(startMat)) {
            return new FellResult(FellOutcome.NOT_A_TREE, null, 0);
        }
        Ctx ctx = gate(f, world);
        if (ctx == null || !ctx.registryActive) return new FellResult(FellOutcome.PROTECTED, "NO_PROTECTION_LAYER", 0);
        // Survey: BFS over connected log/leaves cells (loaded chunks only),
        // plus the below-cell of every log so the planner can judge bases.
        Map<String, com.argutus.npcs.logic.TreeFellMath.Cell> survey = new HashMap<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(new int[]{x, y, z});
        seen.add(x + "," + y + "," + z);
        while (!queue.isEmpty() && survey.size() < 1500) {
            int[] c = queue.poll();
            if (!world.isChunkLoaded(c[0] >> 4, c[2] >> 4)) continue;
            TerraformMath.BlockFacts bf = ctx.facts(c[0], c[1], c[2]);
            survey.put(c[0] + "," + c[1] + "," + c[2],
                    new com.argutus.npcs.logic.TreeFellMath.Cell(bf.material(), bf.registryPlaced(), bf.inOwnClaim()));
            if (TerraformMath.isLog(bf.material())) {
                String belowKey = c[0] + "," + (c[1] - 1) + "," + c[2];
                if (!survey.containsKey(belowKey) && world.isChunkLoaded(c[0] >> 4, c[2] >> 4)) {
                    TerraformMath.BlockFacts bb = ctx.facts(c[0], c[1] - 1, c[2]);
                    survey.put(belowKey, new com.argutus.npcs.logic.TreeFellMath.Cell(
                            bb.material(), bb.registryPlaced(), bb.inOwnClaim()));
                }
            }
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                int nx = c[0] + dx, ny = c[1] + dy, nz = c[2] + dz;
                String nk = nx + "," + ny + "," + nz;
                if (seen.contains(nk)) continue;
                if (!world.isChunkLoaded(nx >> 4, nz >> 4)) continue;
                Block nb = world.getBlockAt(nx, ny, nz);
                String nm = nb.getType().name();
                if (TerraformMath.isLog(nm) || TerraformMath.isLeaves(nm)) {
                    seen.add(nk);
                    queue.add(new int[]{nx, ny, nz});
                }
            }
        }
        var plan = com.argutus.npcs.logic.TreeFellMath.plan(survey, x + "," + y + "," + z);
        if (plan.protectedTree()) return new FellResult(FellOutcome.PROTECTED, plan.note(), 0);
        if (plan.clearLogs().isEmpty() && plan.clearLeaves().isEmpty()) {
            return new FellResult(FellOutcome.NOT_A_TREE, plan.note(), 0);
        }
        // Execute: leaves first (collect natural drops), then logs (one item each).
        List<ItemStack> haul = new ArrayList<>();
        for (String k : plan.clearLeaves()) {
            String[] p = k.split(",");
            Block b = world.getBlockAt(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            if (TerraformMath.isLeaves(b.getType().name())) {
                haul.addAll(b.getDrops());
                b.setType(Material.AIR);
            }
        }
        int logs = 0;
        for (String k : plan.clearLogs()) {
            String[] p = k.split(",");
            Block b = world.getBlockAt(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            if (TerraformMath.isLog(b.getType().name())) {
                haul.add(new ItemStack(b.getType(), 1));
                b.setType(Material.AIR);
                logs++;
            }
        }
        for (ItemStack stack : haul) {
            if (stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0) continue;
            boolean stored = false;
            if (chest != null) stored = chest.addItem(stack).isEmpty();
            if (!stored && dropAt != null && dropAt.getWorld() != null) {
                dropAt.getWorld().dropItemNaturally(dropAt, stack);
            }
        }
        return new FellResult(FellOutcome.FELLED, plan.note(), logs);
    }

    // ------------------------------------------------------------ entry points

    /**
     * Prepare a building plot (the template footprint at origin).
     * Returns the plot grade (the origin column's natural ground
     * top) when prep ran, or Integer.MIN_VALUE when prep is inactive
     * or the origin column is untouchable — the caller then keeps
     * its existing origin and behaviour exactly.
     */
    public int prepareBuilding(FactionsHook.FactionInfo f, String template, Location origin) {
        return prepareBuilding(f, template, origin, null);
    }

    /** §36: town-scoped variant — spoil routes to the town store named by storeKey (null = faction store). */
    public int prepareBuilding(FactionsHook.FactionInfo f, String template, Location origin, String storeKey) {
        if (f == null || origin == null || origin.getWorld() == null) return Integer.MIN_VALUE;
        Ctx ctx = gate(f, origin.getWorld());
        if (ctx == null) return Integer.MIN_VALUE;
        ctx.storeKey = storeKey;
        World w = ctx.world;
        int[] fp = Templates.footprint(template);
        List<int[]> columns = new ArrayList<>();
        Map<String, Scan> scans = new HashMap<>();
        for (int dx = 0; dx < fp[0]; dx++) {
            for (int dz = 0; dz < fp[1]; dz++) {
                int x = origin.getBlockX() + dx, z = origin.getBlockZ() + dz;
                columns.add(new int[]{x, z});
                scans.put(x + "," + z, scan(w, x, z));
            }
        }
        Scan originScan = scans.get(origin.getBlockX() + "," + origin.getBlockZ());
        if (originScan == null || originScan.liquid()) return Integer.MIN_VALUE;
        TerraformMath.BlockFacts originGround = ctx.facts(origin.getBlockX(), originScan.groundTopY(), origin.getBlockZ());
        if (!originGround.inOwnClaim()
                || !TerraformMath.groundIsNatural(originGround, ctx.whitelist, ctx.registryActive, ctx.seedActive)) {
            logger.info("Site prep (§35) skipped for " + f.name() + " at " + origin.getBlockX() + ","
                    + origin.getBlockZ() + ": plot origin is not natural ground in the faction's own claims.");
            return Integer.MIN_VALUE;
        }
        int grade = originScan.groundTopY();
        int logs = fellTreesIn(ctx, columns, scans);
        int changedBefore = ctx.changed;
        for (int[] col : columns) {
            if (!ctx.budgetLeft()) break;
            TerraformMath.ColumnSurvey survey = survey(ctx, col[0], col[1], scans.get(col[0] + "," + col[1]));
            TerraformMath.ColumnPlan plan = TerraformMath.planColumn(grade, ctx.cap, survey,
                    ctx.whitelist, ctx.registryActive, ctx.seedActive);
            applyPlan(ctx, survey, plan);
        }
        routeHaul(ctx, new Location(w, origin.getBlockX(), grade + 1, origin.getBlockZ()));
        if (ctx.changed > 0 || logs > 0) {
            logger.info("Site prep (§35) for " + f.name() + " (" + template + ") at " + origin.getBlockX() + ","
                    + origin.getBlockZ() + ": grade " + grade + ", felled " + logs + " log(s), "
                    + (ctx.changed - changedBefore) + " earth block(s) levelled"
                    + (ctx.budgetHit ? " (prep budget reached - the rest was left as-is)" : "") + ".");
        }
        return grade;
    }

    /**
     * Prepare a road corridor (columns in path-emission order).
     * Returns the per-column grade line (clamped walk over natural
     * ground tops, earthworks applied where the protection allows),
     * or null when prep is inactive — the caller then keeps its
     * existing surface-following behaviour exactly. Columns beyond
     * the survey budget keep their heightmap top in the grade line
     * and get no earthworks.
     */
    public int[] prepareRoad(FactionsHook.FactionInfo f, World world, List<int[]> columns) {
        if (f == null || world == null || columns == null || columns.isEmpty()) return null;
        Ctx ctx = gate(f, world);
        if (ctx == null) return null;
        int n = columns.size();
        int surveyed = Math.min(n, roadMaxColumns());
        Map<String, Scan> scans = new HashMap<>();
        List<int[]> surveyedColumns = new ArrayList<>();
        int[] tops = new int[n];
        for (int i = 0; i < n; i++) {
            int[] col = columns.get(i);
            if (i < surveyed) {
                Scan s = scan(world, col[0], col[1]);
                scans.put(col[0] + "," + col[1], s);
                surveyedColumns.add(col);
                tops[i] = s.groundTopY();
            } else {
                tops[i] = world.getHighestBlockYAt(col[0], col[1]);
            }
        }
        int logs = fellTreesIn(ctx, surveyedColumns, scans);
        int[] grades = TerraformMath.roadGrades(tops);
        for (int i = 0; i < surveyed; i++) {
            if (!ctx.budgetLeft()) break;
            int[] col = columns.get(i);
            TerraformMath.ColumnSurvey survey = survey(ctx, col[0], col[1], scans.get(col[0] + "," + col[1]));
            TerraformMath.ColumnPlan plan = TerraformMath.planColumn(grades[i], ctx.cap, survey,
                    ctx.whitelist, ctx.registryActive, ctx.seedActive);
            applyPlan(ctx, survey, plan);
        }
        if (!surveyedColumns.isEmpty()) {
            int[] first = surveyedColumns.get(0);
            routeHaul(ctx, new Location(world, first[0], tops[0] + 1, first[1]));
        }
        if (ctx.changed > 0 || logs > 0) {
            logger.info("Road site prep (§35) for " + f.name() + ": " + surveyed + " column(s) surveyed, felled "
                    + logs + " log(s), " + ctx.changed + " block(s) changed"
                    + (ctx.budgetHit ? " (prep budget reached - the rest was left as-is)" : "") + ".");
        }
        return grades;
    }
}
