package com.argutus.npcs.build;

import com.argutus.npcs.hook.FactionsHook;
import com.argutus.npcs.logic.SiteSurveyMath;
import com.argutus.npcs.logic.TerraformMath;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * SITE SURVEY runtime (SPEC §42) — the world-walking half of the
 * §42 survey; every rule lives in logic/SiteSurveyMath, this class
 * only samples terrain and spends chunks. ONE implementation, two
 * callers (the brief's law): NpcManager's Phase 9 capital search
 * (surveyCapital) and TownManager's §36 NPC town-founding site
 * pick (judgeSite) share the sampling, the suitability predicate
 * and the per-cycle generation budget.
 *
 * Perf shape: the survey runs ONLY from daily-cycle entry points
 * (seeding retry, town founding pass) — never from the tick loop.
 * Per cycle it evaluates a bounded window of spiral candidates
 * (director.seeding.candidates-per-cycle), samples a 5×5 column
 * grid per candidate, and generates at most
 * director.seeding.chunk-generation-budget NEW chunks, candidate
 * plots only — never a blanket area fill.
 */
public final class SiteSurvey {

    /** Plot half-size sampled around a candidate center (a 17×17 founding clearing). */
    public static final int PLOT_RADIUS = 8;
    private static final int SAMPLE_STEP = 4;

    /** Ground-cover the column scan steps through, mirrored from SitePrep (§35). */
    private static final Set<String> VEGETATION = Set.of(
            "SHORT_GRASS", "TALL_GRASS", "FERN", "LARGE_FERN", "DEAD_BUSH", "SNOW",
            "DANDELION", "POPPY", "BLUE_ORCHID", "ALLIUM", "AZURE_BLUET", "RED_TULIP",
            "ORANGE_TULIP", "WHITE_TULIP", "PINK_TULIP", "OXEYE_DAISY", "CORNFLOWER",
            "LILY_OF_THE_VALLEY", "SUNFLOWER", "LILAC", "ROSE_BUSH", "PEONY",
            "TORCHFLOWER", "PITCHER_PLANT", "VINE", "GLOW_LICHEN", "SWEET_BERRY_BUSH");

    private final JavaPlugin plugin;
    private final FactionsHook factions;
    /** Chunk keys ("world:cx,cz") this instance generated in the current cycle — bookkeeping for the log line. */
    private final Set<String> generatedThisCycle = new HashSet<>();

    public SiteSurvey(JavaPlugin plugin, FactionsHook factions) {
        this.plugin = plugin;
        this.factions = factions;
    }

    // ------------------------------------------------------------ config

    public int maxRadius() { return Math.max(64, plugin.getConfig().getInt("director.seeding.site-search-max-radius", 2000)); }
    public int stepBlocks() { return Math.max(16, plugin.getConfig().getInt("director.seeding.site-search-step-blocks", 48)); }
    public int candidatesPerCycle() { return Math.max(1, plugin.getConfig().getInt("director.seeding.candidates-per-cycle", 120)); }
    public int generationBudgetCap() { return Math.max(0, plugin.getConfig().getInt("director.seeding.chunk-generation-budget", 25)); }
    /** The REAL §35 levelling cap — the survey's slope envelope is computed from it, never a private copy. */
    public int terraformCap() { return Math.max(0, plugin.getConfig().getInt("director.terraform.max-height-delta", 3)); }

    public void beginCycle() { generatedThisCycle.clear(); }
    public int generatedThisCycle() { return generatedThisCycle.size(); }

    // ------------------------------------------------------------ claims

    /**
     * Chunk keys ("cx,cz") of every claim in the world NOT owned
     * by excludeFaction (null excludes nobody — for a brand-new
     * seeded faction every existing claim is foreign). Claims are
     * chunks, so this set answers claim questions at exactly the
     * granularity the Factions store keeps.
     */
    public Set<String> foreignClaimChunks(String worldName, UUID excludeFaction) {
        Set<String> out = new HashSet<>();
        for (var f : factions.allFactions()) {
            if (excludeFaction != null && excludeFaction.equals(f.id())) continue;
            for (String key : factions.claimKeys(f.id())) {
                String[] p = key.split(":");
                if (p.length != 3 || !p[0].equals(worldName)) continue;
                try { out.add(Integer.parseInt(p[1]) + "," + Integer.parseInt(p[2])); }
                catch (NumberFormatException ignored) { /* malformed key: not a claim we can map */ }
            }
        }
        return out;
    }

    private static boolean claimedByOther(int x, int z, Set<String> foreignChunks) {
        for (int dx = -PLOT_RADIUS; dx <= PLOT_RADIUS; dx += SAMPLE_STEP)
            for (int dz = -PLOT_RADIUS; dz <= PLOT_RADIUS; dz += SAMPLE_STEP)
                if (foreignChunks.contains(((x + dx) >> 4) + "," + ((z + dz) >> 4))) return true;
        return false;
    }

    public boolean insideSpawnProtection(World world, int x, int z) {
        Location spawn = world.getSpawnLocation();
        int radius = 16;
        try { radius = plugin.getServer().getSpawnRadius(); } catch (Throwable ignored) { /* hybrid accessor: default stands */ }
        return Math.hypot(spawn.getBlockX() - x, spawn.getBlockZ() - z) <= radius + PLOT_RADIUS;
    }

    // ------------------------------------------------------------ terrain sampling

    private record Column(int groundY, int liquid) {}   // liquid: 0 none, 1 water, 2 lava

    /** A column's natural ground top — SitePrep's (§35) scan discipline: down through air, logs, leaves and vegetation. */
    private Column scanColumn(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z);
        while (y > w.getMinHeight()) {
            Block b = w.getBlockAt(x, y, z);
            Material t = b.getType();
            if (t == Material.AIR || t == Material.CAVE_AIR || t == Material.VOID_AIR) { y--; continue; }
            String name = t.name();
            if (TerraformMath.isLog(name) || TerraformMath.isLeaves(name) || VEGETATION.contains(name)) { y--; continue; }
            if (t == Material.WATER) return new Column(y, 1);
            if (t == Material.LAVA) return new Column(y, 2);
            return new Column(y, 0);
        }
        return new Column(y, 0);
    }

    /** The center column's ground top (the founding Y). Caller guarantees the chunk is available. */
    public int groundY(World w, int x, int z) {
        return scanColumn(w, x, z).groundY();
    }

    // ------------------------------------------------------------ plot sampling (§47)

    /** Natural ground materials — the pre-§47 planner's natural-top set, read as GROUND after the scan steps through cover. */
    private static final Set<String> NATURAL_GROUND = Set.of("GRASS_BLOCK", "DIRT", "COARSE_DIRT", "ROOTED_DIRT",
            "PODZOL", "MYCELIUM", "STONE", "ANDESITE", "DIORITE", "GRANITE", "GRAVEL", "SAND", "RED_SAND",
            "SANDSTONE", "RED_SANDSTONE", "SNOW", "SNOW_BLOCK", "ICE", "PACKED_ICE", "CLAY", "TERRACOTTA",
            "BEDROCK", "MOSS_BLOCK", "MUD");

    /**
     * Facts for one 11×11 build plot (§47): ground height range with
     * the canopy EXCLUDED (the same scan discipline as scanColumn —
     * down through air, logs, leaves and vegetation), liquid
     * presence, structure occupancy, and whether trees stand on it.
     * Occupancy is judged on the GROUND the scan lands on: a worked
     * or built material there (planks, farmland, paths, wall blocks,
     * torches…) means a structure — never demolish a build for a
     * plot. A log the scan stops at counts as worked wood ONLY when
     * no sampled column in the footprint carries a canopy (a forest
     * has leaves somewhere; a log cabin does not) — so a trunk at a
     * forest's edge still reads as a tree, not a building.
     */
    public record PlotSample(boolean liquidPresent, boolean occupied, boolean treesPresent,
                             int groundMinY, int groundMaxY, int groundSamples) {}

    private record PlotColumn(int groundY, int liquid, String groundMaterial, boolean canopy, boolean logTop) {}

    private PlotColumn scanPlotColumn(World w, int x, int z) {
        int y = w.getHighestBlockYAt(x, z);
        boolean canopy = false;
        while (y > w.getMinHeight()) {
            Block b = w.getBlockAt(x, y, z);
            Material t = b.getType();
            if (t == Material.AIR || t == Material.CAVE_AIR || t == Material.VOID_AIR) { y--; continue; }
            String name = t.name();
            if (TerraformMath.isLeaves(name)) { canopy = true; y--; continue; }
            if (TerraformMath.isLog(name)) {
                if (canopy) { y--; continue; }   // trunk under its own canopy: tree — step through
                return new PlotColumn(y, 0, name, false, true);   // log with no canopy above in this column
            }
            if (VEGETATION.contains(name)) { y--; continue; }
            if (t == Material.WATER) return new PlotColumn(y, 1, name, canopy, false);
            if (t == Material.LAVA) return new PlotColumn(y, 2, name, canopy, false);
            return new PlotColumn(y, 0, name, canopy, false);
        }
        return new PlotColumn(y, 0, "AIR", canopy, false);
    }

    /** Sample the 11×11 plot whose origin (min corner) is (ox, oz). Caller guarantees the chunks are available. */
    public PlotSample samplePlot(World w, int ox, int oz) {
        List<PlotColumn> cols = new ArrayList<>(36);
        for (int dx = 0; dx <= 10; dx += 2)
            for (int dz = 0; dz <= 10; dz += 2)
                cols.add(scanPlotColumn(w, ox + dx, oz + dz));
        boolean anyCanopy = cols.stream().anyMatch(PlotColumn::canopy);
        boolean liquid = false, occupied = false;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, samples = 0;
        for (PlotColumn c : cols) {
            if (c.liquid() != 0) { liquid = true; continue; }
            samples++;
            if (c.groundY() < minY) minY = c.groundY();
            if (c.groundY() > maxY) maxY = c.groundY();
            if (!NATURAL_GROUND.contains(c.groundMaterial())) occupied = true;
            if (c.logTop() && !anyCanopy) occupied = true;   // worked wood (a cabin), not a forest edge
        }
        return new PlotSample(liquid, occupied, anyCanopy,
                samples == 0 ? 0 : minY, samples == 0 ? 0 : maxY, samples);
    }

    /** Sample the plot facts at a candidate. Caller guarantees the plot chunks are available. */
    public SiteSurveyMath.Facts sampleFacts(World w, int x, int z, Set<String> foreignChunks,
                                            boolean insideSpawnProtection) {
        boolean water = false, lava = false;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, samples = 0;
        for (int dx = -PLOT_RADIUS; dx <= PLOT_RADIUS; dx += SAMPLE_STEP)
            for (int dz = -PLOT_RADIUS; dz <= PLOT_RADIUS; dz += SAMPLE_STEP) {
                Column c = scanColumn(w, x + dx, z + dz);
                if (c.liquid() == 1) water = true;
                else if (c.liquid() == 2) lava = true;
                else { samples++; if (c.groundY() < minY) minY = c.groundY(); if (c.groundY() > maxY) maxY = c.groundY(); }
            }
        return new SiteSurveyMath.Facts(water, lava, claimedByOther(x, z, foreignChunks),
                insideSpawnProtection, samples == 0 ? 0 : minY, samples == 0 ? 0 : maxY, samples);
    }

    // ------------------------------------------------------------ chunk availability

    private static List<int[]> plotChunks(int x, int z) {
        List<int[]> out = new ArrayList<>(4);
        int x0 = (x - PLOT_RADIUS) >> 4, x1 = (x + PLOT_RADIUS) >> 4;
        int z0 = (z - PLOT_RADIUS) >> 4, z1 = (z + PLOT_RADIUS) >> 4;
        for (int cx = x0; cx <= x1; cx++) for (int cz = z0; cz <= z1; cz++) out.add(new int[]{cx, cz});
        return out;
    }

    /**
     * Make every chunk under the plot available, generating the
     * missing ones against the cycle budget. ATOMIC on budget: if
     * the budget cannot cover ALL missing chunks, nothing is
     * generated and the candidate is deferred to a later cycle.
     * Returns false when the chunks could not be made available
     * (budget, or the world refused a chunk).
     */
    public boolean ensurePlotChunks(World w, int x, int z, SiteSurveyMath.Budget budget) {
        List<int[]> missing = new ArrayList<>();
        for (int[] c : plotChunks(x, z)) {
            boolean generated;
            try { generated = w.isChunkGenerated(c[0], c[1]); }
            catch (RuntimeException e) { return false; }   // hybrid region accessor: treat as unavailable
            if (!generated) missing.add(c);
        }
        if (!missing.isEmpty()) {
            if (!budget.trySpend(missing.size())) return false;
            for (int[] c : missing) {
                try { w.getChunkAt(c[0], c[1]); }
                catch (RuntimeException e) { return false; }   // budget spent, candidate deferred — logged by the caller
                generatedThisCycle.add(w.getName() + ":" + c[0] + "," + c[1]);
            }
        }
        return true;
    }

    private static boolean centerGenerated(World w, int x, int z) {
        try { return w.isChunkGenerated(x >> 4, z >> 4); }
        catch (RuntimeException e) { return false; }
    }

    // ------------------------------------------------------------ village scan (§64, 1.5.22)

    /**
     * What a village looks like to the census: the bell (the civic
     * anchor — a village without its bell is not read as a village),
     * real beds in real houses, and the workstation census the
     * Director plans against. Detection is honest about its basis:
     * beds/bells/lecterns/barrels/smokers/furnaces are block
     * entities (cheap, exact); the remaining workstations are
     * counted by a bounded block scan over the 3×3-chunk footprint
     * around the center, loaded/generated chunks only — an
     * unloaded chunk contributes nothing (unknown is not zero,
     * §60's rule; the daily rescan corrects undercounts).
     */
    public record VillageScan(int beds, int houses, List<String> bedRefs, String bellRef,
                              java.util.Map<String, Integer> census, boolean churchPresent) {}

    private static final java.util.Map<String, String> WORKSTATION_CENSUS = java.util.Map.ofEntries(
            java.util.Map.entry("SMITHING_TABLE", "smithy"), java.util.Map.entry("BLAST_FURNACE", "smithy"),
            java.util.Map.entry("GRINDSTONE", "smithy"),
            java.util.Map.entry("LOOM", "shepherd"), java.util.Map.entry("BARREL", "fisher"),
            java.util.Map.entry("SMOKER", "butcher"), java.util.Map.entry("CAULDRON", "tannery"),
            java.util.Map.entry("FLETCHING_TABLE", "fletcher"), java.util.Map.entry("STONECUTTER", "mason"),
            java.util.Map.entry("CARTOGRAPHY_TABLE", "cartographer"), java.util.Map.entry("COMPOSTER", "farms"));

    /** Scan the 3×3 chunks around (x,z) for a village. Returns null when no bell or too few beds are found. */
    public VillageScan scanVillage(World w, int x, int z, int minBeds) {
        int ccx = x >> 4, ccz = z >> 4;
        List<int[]> bedPts = new ArrayList<>();
        List<String> bedRefs = new ArrayList<>();
        String bellRef = null;
        boolean church = false;
        int brewingStands = 0, barrelTiles = 0; // §66 (1.5.24): the tavern census heuristic counts both
        java.util.Map<String, Integer> census = new java.util.LinkedHashMap<>();
        int farmland = 0;
        for (int cx = ccx - 1; cx <= ccx + 1; cx++) {
            for (int cz = ccz - 1; cz <= ccz + 1; cz++) {
                boolean available;
                try { available = w.isChunkLoaded(cx, cz) || w.isChunkGenerated(cx, cz); }
                catch (RuntimeException e) { available = false; }
                if (!available) continue;
                org.bukkit.Chunk chunk;
                try { chunk = w.getChunkAt(cx, cz); } catch (RuntimeException e) { continue; }
                for (org.bukkit.block.BlockState state : chunk.getTileEntities()) {
                    String type = state.getType().name();
                    if (type.equals("BELL")) {
                        if (bellRef == null) bellRef = BuildEngine.locRef(state.getLocation());
                    } else if (type.endsWith("_BED") || type.equals("BED")) {
                        bedPts.add(new int[]{state.getX(), state.getZ()});
                        bedRefs.add(BuildEngine.locRef(state.getLocation()));
                    } else if (type.equals("BREWING_STAND")) {
                        church = true;
                        brewingStands++;
                    } else if (type.equals("BARREL")) {
                        barrelTiles++;
                    } else if (type.equals("LECTERN")) {
                        census.merge("library", 1, Integer::sum);
                    }
                }
                // Bounded workstation/farmland block scan (ground band only).
                int baseY = Math.max(w.getMinHeight(), groundY(w, cx * 16 + 8, cz * 16 + 8) - 6);
                int topY = Math.min(w.getMaxHeight() - 1, baseY + 24);
                for (int bx = cx * 16; bx < cx * 16 + 16; bx++) {
                    for (int bz = cz * 16; bz < cz * 16 + 16; bz++) {
                        for (int by = baseY; by <= topY; by++) {
                            String name = w.getBlockAt(bx, by, bz).getType().name();
                            String key = WORKSTATION_CENSUS.get(name);
                            if (key != null) census.merge(key, 1, Integer::sum);
                            else if (name.equals("FARMLAND")) farmland++;
                        }
                    }
                }
            }
        }
        if (bellRef == null || bedRefs.size() < Math.max(1, minBeds)) return null;
        // Houses: bed clusters — beds within 10 blocks of each other are one house's.
        int houses = 0;
        List<int[]> rest = new ArrayList<>(bedPts);
        while (!rest.isEmpty()) {
            houses++;
            int[] seed = rest.remove(rest.size() - 1);
            List<int[]> cluster = new ArrayList<>(List.of(seed));
            for (int i = 0; i < cluster.size(); i++) {
                int[] c = cluster.get(i);
                for (int j = rest.size() - 1; j >= 0; j--) {
                    int[] p = rest.get(j);
                    if (Math.abs(p[0] - c[0]) <= 10 && Math.abs(p[1] - c[1]) <= 10) { cluster.add(p); rest.remove(j); }
                }
            }
        }
        if (farmland > 0) census.merge("farms", Math.max(census.getOrDefault("farms", 0), (farmland + 39) / 40), Integer::sum);
        // §66 (1.5.24): the village TAVERN, read the way the census reads everything —
        // from what's standing. One brewing stand is the cleric's (the church above);
        // a SECOND brewing stand, or a brewing stand among three or more barrels,
        // is a working brew-house: the village tavern. Named heuristic, stated in
        // SPEC §66.10 — the census never invents a building it cannot point at.
        if (brewingStands >= 2 || (brewingStands >= 1 && barrelTiles >= 3)) census.put("tavern", 1);
        // §69 (1.5.34, L6): LODGING, read the way the census reads everything —
        // spare beds in village houses beyond the resident households (the
        // house count is the census's resident proxy), capped at 4. Lodging
        // is a SERVICE, not culture: it never originates a draw (§64's law).
        census.put("lodging", com.argutus.npcs.logic.LodgingMath.villageSpareBeds(bedRefs.size(), houses));
        if (church) census.put("church", 1);
        census.put("houses", houses);
        return new VillageScan(bedRefs.size(), houses, bedRefs, bellRef, census, church);
    }

    // ------------------------------------------------------------ the capital survey

    /**
     * One cycle of the capital survey. location = the found site
     * (null when the window produced none); endCursor = the
     * resume point for the next cycle (the found index + 1 on
     * success; the first budget-deferred index when starvation
     * cut the window short, so deferred ground is revisited);
     * exhausted = the window reached the max-radius edge.
     * §64: village = the village census when the returned site IS
     * a village (a village site is PREFERRED over an earlier raw
     * site within the same window — VillageMath.preferredSite).
     */
    public record Result(Location location, long endCursor, int evaluated, int deferred, boolean exhausted,
                         VillageScan village) {}

    public Result surveyCapital(World world, int centerX, int centerZ, long cursor,
                                SiteSurveyMath.Budget budget, Set<String> foreignChunks) {
        int step = stepBlocks();
        long total = SiteSurveyMath.cellsWithin(maxRadius(), step);
        long start = Math.max(0, Math.min(cursor, total));
        List<Long> window = new ArrayList<>();
        for (long i = start; i < total && window.size() < candidatesPerCycle(); i++) window.add(i);
        boolean exhausted = start + window.size() >= total;
        boolean[] gen = new boolean[window.size()];
        for (int i = 0; i < window.size(); i++) {
            int[] off = SiteSurveyMath.spiralOffset(window.get(i));
            gen[i] = centerGenerated(world, centerX + off[0] * step, centerZ + off[1] * step);
        }
        int evaluated = 0, deferred = 0;
        long firstDeferred = -1;
        // §64: the first SUITABLE raw site is remembered, not returned at
        // once — a village later in the same window is preferred over it
        // (VillageMath.preferredSite). Determinism, budget and cursor law
        // are unchanged; the window is simply walked to its end.
        Location firstSuitable = null; long firstSuitableIndex = -1;
        for (int idx : SiteSurveyMath.evaluationOrder(gen)) {
            long candIndex = window.get(idx);
            int[] off = SiteSurveyMath.spiralOffset(candIndex);
            int x = centerX + off[0] * step, z = centerZ + off[1] * step;
            boolean spawnProt = insideSpawnProtection(world, x, z);
            // Cheap facts first — a candidate the claim/spawn laws refuse
            // never costs a chunk generation or a terrain sample.
            var cheap = new SiteSurveyMath.Facts(false, false, claimedByOther(x, z, foreignChunks),
                    spawnProt, 0, 0, 1);
            if (SiteSurveyMath.judge(cheap, terraformCap())
                    != SiteSurveyMath.Verdict.SUITABLE) { evaluated++; continue; }
            if (!ensurePlotChunks(world, x, z, budget)) {
                deferred++;
                if (firstDeferred < 0) firstDeferred = candIndex;
                continue;
            }
            SiteSurveyMath.Facts facts;
            try { facts = sampleFacts(world, x, z, foreignChunks, spawnProt); }
            catch (RuntimeException e) { evaluated++; continue; }   // one bad candidate never kills the survey
            evaluated++;
            if (SiteSurveyMath.judge(facts, terraformCap())
                    == SiteSurveyMath.Verdict.SUITABLE) {
                int gy = groundY(world, x, z);
                Location loc = new Location(world, x, gy + 1, z);
                // §64: is this site a villager village? (Its footprint already
                // passed the foreign-claims gate — a claimed village is blocked
                // by the same cheap judge above, exactly as for any founding.)
                VillageScan scan = null;
                try { scan = scanVillage(world, x, z, plugin.getConfig().getInt("villages.min-beds", 3)); }
                catch (RuntimeException e) { /* a bad scan never kills the survey */ }
                if (scan != null) return new Result(loc, candIndex + 1, evaluated, deferred, exhausted, scan);
                if (firstSuitable == null) { firstSuitable = loc; firstSuitableIndex = candIndex; }
            }
        }
        if (firstSuitable != null) return new Result(firstSuitable, firstSuitableIndex + 1, evaluated, deferred, exhausted, null);
        long endCursor = firstDeferred >= 0 ? firstDeferred : start + window.size();
        return new Result(null, endCursor, evaluated, deferred, exhausted, null);
    }

    // ------------------------------------------------------------ one-site judging (town founding)

    /**
     * Judge ONE specific site (the §36 NPC town-founding caller,
     * whose candidates are the faction's own claims and whose
     * ownership gate was already proven by the caller — the survey
     * judges terrain only, under the same predicate and the same
     * no-distance law). Returns null when the site's chunks could
     * not be made available within budget.
     */
    public SiteSurveyMath.Verdict judgeSite(World world, int x, int z, SiteSurveyMath.Budget budget,
                                            Set<String> foreignChunks) {
        if (!ensurePlotChunks(world, x, z, budget)) return null;
        SiteSurveyMath.Facts facts;
        try { facts = sampleFacts(world, x, z, foreignChunks, insideSpawnProtection(world, x, z)); }
        catch (RuntimeException e) { return null; }
        return SiteSurveyMath.judge(facts, terraformCap());
    }
}
