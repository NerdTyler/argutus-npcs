package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Director TERRAFORM math (SPEC §35, Tyler ruling 2026-11-28
 * 16:40 EST: "allow npcs to tear down trees and flatten terrain
 * SLIGHTLY but leave player builds alone, maybe even checking the
 * seed vs the current blocks placed"). Pure logic — the runtime
 * (build/SitePrep) surveys the world, this class judges every block.
 *
 * Site prep may fell trees and level a plot toward its grade, but
 * ONLY inside the building faction's own claims and ONLY through a
 * three-layer player-build protection, fail-safe at every layer —
 * any doubt protects the block:
 *
 *   (a) PLACED-BLOCK REGISTRY — ArgutusCore's jobs anti-farm tracker
 *       (hook/CoreHook). A recorded player-placed block is NEVER
 *       touched.
 *   (b) SEED-DIFF — the live block is compared against what the
 *       world generator would place at that exact position for the
 *       world's seed (build/NaturalTerrainOracle). DIFFERS means
 *       player-modified: protect. UNKNOWN (the oracle cannot answer
 *       for that chunk) also protects — never guess-clear.
 *   (c) TREE RULE — a tree is clearable only when its trunk-base
 *       block passes (a) and (b) as natural; one protected trunk
 *       block protects the whole tree (a player-planted tree is a
 *       build).
 *
 * On top of the layers: only whitelisted NATURAL materials may be
 * removed at all (containers / block entities / crafted blocks /
 * ores / bedrock / liquids never), and levelling is capped at
 * ±max-height-delta per column ("slightly" is the law — beyond the
 * cap the column is left exactly as it is).
 *
 * A protection layer that is switched off in config ABSTAINS (the
 * remaining layer decides alone). A layer that is on but cannot
 * answer for a specific block protects that block. Prep as a whole
 * only runs when at least one layer is active — see
 * prepDisabledReason.
 */
public final class TerraformMath {
    private TerraformMath() {}

    /** Seed-diff verdict for one block, mirrored from the runtime oracle. */
    public enum Seed { NATURAL, DIFFERS, UNKNOWN }

    /**
     * Everything the predicate needs to know about one block.
     * registryPlaced is only consulted when the registry layer is
     * active; seed only when the seed layer is active.
     */
    public record BlockFacts(String material, boolean blockEntity, boolean inOwnClaim,
                             boolean registryPlaced, Seed seed) {}

    /** Materials that may never be removed even if a config whitelist names them. */
    public static final Set<String> NEVER_REMOVE = Set.of("BEDROCK", "WATER", "LAVA");

    /**
     * Vegetation the ground scan looks through — hoisted here in
     * §70 (1.5.34) from SitePrep's private copy so prep and the
     * build step's per-cell foliage clearing read ONE definition
     * (the §70.3 shared foliage set lives in BuildMath, built on
     * this list + the whitelist's natural logs/leaves).
     */
    public static final Set<String> VEGETATION = Set.of(
            "SHORT_GRASS", "TALL_GRASS", "FERN", "LARGE_FERN", "DEAD_BUSH", "SNOW",
            "DANDELION", "POPPY", "BLUE_ORCHID", "ALLIUM", "AZURE_BLUET", "RED_TULIP",
            "ORANGE_TULIP", "WHITE_TULIP", "PINK_TULIP", "OXEYE_DAISY", "CORNFLOWER",
            "LILY_OF_THE_VALLEY", "SUNFLOWER", "LILAC", "ROSE_BUSH", "PEONY",
            "TORCHFLOWER", "PITCHER_PLANT", "VINE", "GLOW_LICHEN", "SWEET_BERRY_BUSH");

    /**
     * Default removable naturals (config director.terraform.whitelist
     * replaces this list wholesale when present). Logs and leaves of
     * every natural wood type; stripped logs are NOT natural (an axe
     * made them) and are deliberately absent.
     */
    public static final Set<String> DEFAULT_WHITELIST = Set.of(
            "DIRT", "GRASS_BLOCK", "COARSE_DIRT", "PODZOL", "ROOTED_DIRT", "MUD",
            "SAND", "RED_SAND", "GRAVEL", "CLAY",
            "STONE", "ANDESITE", "DIORITE", "GRANITE", "DEEPSLATE", "COBBLE_DEEPSLATE",
            "SNOW", "SNOW_BLOCK", "ICE",
            "TERRACOTTA", "WHITE_TERRACOTTA", "ORANGE_TERRACOTTA", "MAGENTA_TERRACOTTA",
            "LIGHT_BLUE_TERRACOTTA", "YELLOW_TERRACOTTA", "LIME_TERRACOTTA", "PINK_TERRACOTTA",
            "GRAY_TERRACOTTA", "LIGHT_GRAY_TERRACOTTA", "CYAN_TERRACOTTA", "PURPLE_TERRACOTTA",
            "BLUE_TERRACOTTA", "BROWN_TERRACOTTA", "GREEN_TERRACOTTA", "RED_TERRACOTTA",
            "BLACK_TERRACOTTA",
            "OAK_LOG", "SPRUCE_LOG", "BIRCH_LOG", "JUNGLE_LOG", "ACACIA_LOG",
            "DARK_OAK_LOG", "MANGROVE_LOG", "CHERRY_LOG", "PALE_OAK_LOG",
            "OAK_LEAVES", "SPRUCE_LEAVES", "BIRCH_LEAVES", "JUNGLE_LEAVES", "ACACIA_LEAVES",
            "DARK_OAK_LEAVES", "MANGROVE_LEAVES", "CHERRY_LEAVES", "PALE_OAK_LEAVES",
            "AZALEA_LEAVES", "FLOWERING_AZALEA_LEAVES");

    public static boolean isLog(String material) {
        return material != null && material.endsWith("_LOG");
    }

    public static boolean isLeaves(String material) {
        return material != null && material.endsWith("_LEAVES");
    }

    /**
     * The removal predicate. Returns null when the block may be
     * removed, otherwise the protection reason (for logs / tests).
     * Every check is fail-safe: a missing fact protects.
     */
    public static String removalRejection(BlockFacts b, Set<String> whitelist,
                                          boolean registryActive, boolean seedActive) {
        if (b == null || b.material() == null) return "NO_FACTS";
        if (!b.inOwnClaim()) return "OUTSIDE_OWN_CLAIMS";          // prep NEVER reaches outside the faction's own claims
        if (b.blockEntity()) return "BLOCK_ENTITY";                // containers, signs, spawners... untouchable
        if (NEVER_REMOVE.contains(b.material())) return "NEVER_REMOVE";
        if (whitelist == null || !whitelist.contains(b.material())) return "NOT_WHITELISTED";
        if (registryActive && b.registryPlaced()) return "REGISTRY_PLACED";       // layer (a)
        if (seedActive && b.seed() != Seed.NATURAL) return b.seed() == Seed.DIFFERS
                ? "SEED_DIFFERS" : "SEED_UNKNOWN";                                 // layer (b): unknown protects
        return null;
    }

    public static boolean mayRemove(BlockFacts b, Set<String> whitelist,
                                    boolean registryActive, boolean seedActive) {
        return removalRejection(b, whitelist, registryActive, seedActive) == null;
    }

    /**
     * §70.12 (1.5.38) — the BUILD STEP's foliage predicate. Unlike
     * prep's {@link #removalRejection} (which keeps all three layers:
     * claim, registry, seed-diff), the step judges foliage by the
     * placed-block RECORD alone: in-claim, not a block entity, never
     * a never-remove material, whitelisted, no registry record, and
     * the registry layer ACTIVE (protection is not optional — a step
     * that cannot consult the record clears nothing).
     *
     * WHY NO SEED LAYER AT THE STEP (the house-2 diagnosis): the
     * seed-diff oracle answers what REGENERATION would put in the
     * cell. A tree that GREW after generation (a sapling's growth)
     * reads SEED_DIFFERS; a tree leaning in from outside the
     * regenerated snapshot reads SEED_UNKNOWN. Both pend HELD under
     * "any doubt protects" — so a plain natural birch across a
     * roofline held 17 entries forever (vanilla house 2, live
     * 2026-12-01). Regeneration cannot judge grown or leaning
     * trees; the RECORD can: natural-vs-placed at the step is the
     * absence/presence of a placement record, never a guess. Prep
     * (project start, §35) keeps the seed layer unchanged — it
     * judges ground and standing trees before anything is built.
     */
    public static String stepFoliageRejection(BlockFacts b, Set<String> whitelist, boolean registryActive) {
        if (b == null || b.material() == null) return "NO_FACTS";
        if (!b.inOwnClaim()) return "OUTSIDE_OWN_CLAIMS";
        if (b.blockEntity()) return "BLOCK_ENTITY";
        if (NEVER_REMOVE.contains(b.material())) return "NEVER_REMOVE";
        if (whitelist == null || !whitelist.contains(b.material())) return "NOT_WHITELISTED";
        if (!registryActive) return "NO_PROTECTION_LAYER";
        if (b.registryPlaced()) return "REGISTRY_PLACED";
        return null;
    }

    /**
     * Is this block acceptable as untouched natural GROUND — the
     * surface a column stands on? Ground that fails (crafted surface,
     * player-placed, seed-differs, block entity) makes the whole
     * column hands-off: prep never digs under, fills over, or fells
     * from a build's floor.
     */
    public static boolean groundIsNatural(BlockFacts ground, Set<String> whitelist,
                                          boolean registryActive, boolean seedActive) {
        if (ground == null || ground.blockEntity()) return false;
        if (ground.material() == null || whitelist == null || !whitelist.contains(ground.material())) return false;
        if (registryActive && ground.registryPlaced()) return false;
        return !seedActive || ground.seed() == Seed.NATURAL;
    }

    /**
     * The TREE RULE (layer c). A tree may be felled only when its
     * trunk base — the log block directly on the column's ground top —
     * is itself removable AND stands on natural ground. Returns null
     * when the tree is clearable, else the protection reason.
     */
    public static String treeRejection(BlockFacts baseLog, BlockFacts ground, Set<String> whitelist,
                                       boolean registryActive, boolean seedActive) {
        if (baseLog == null || !isLog(baseLog.material())) return "NOT_A_TREE";
        if (!groundIsNatural(ground, whitelist, registryActive, seedActive)) return "GROUND_NOT_NATURAL";
        return removalRejection(baseLog, whitelist, registryActive, seedActive);
    }

    public static boolean treeClearable(BlockFacts baseLog, BlockFacts ground, Set<String> whitelist,
                                        boolean registryActive, boolean seedActive) {
        return treeRejection(baseLog, ground, whitelist, registryActive, seedActive) == null;
    }

    /** One surveyed column block (y + facts), used by the levelling planner. */
    public record ColumnBlock(int y, BlockFacts facts) {}

    /**
     * One column as surveyed by the runtime.
     *
     * @param groundTopY y of the top natural-ground block (trees and
     *                   vegetation above it are surveyed separately)
     * @param liquid     liquid sits at/above the ground top (pond,
     *                   river edge): the column is hands-off
     * @param stack      facts for the ground block and every block
     *                   from groundTopY down to the lowest Y prep
     *                   could need (grade - cap), TOP FIRST
     */
    public record ColumnSurvey(int x, int z, int groundTopY, boolean liquid, List<ColumnBlock> stack) {
        public BlockFacts factsAt(int y) {
            if (stack == null) return null;
            for (ColumnBlock cb : stack) if (cb.y() == y) return cb.facts();
            return null;
        }
    }

    /**
     * The levelling plan for one column.
     *
     * @param removeYs blocks to remove, TOP FIRST (may be a prefix of
     *                 the ideal span — a protected block stops the
     *                 dig for that column, never undermines it)
     * @param fillToY  fill from groundTopY+1 up to this Y with fill
     *                 material, or -1 for no fill
     * @param note     machine-readable outcome for logs/tests
     */
    public record ColumnPlan(List<Integer> removeYs, int fillToY, String note) {
        public boolean isNoOp() { return removeYs.isEmpty() && fillToY < 0; }
    }

    /**
     * Plan one column toward the plot grade. "Slightly" is enforced
     * here: a column needing more than cap blocks of cut or fill is
     * left EXACTLY as it is (the build proceeds over it or skips, per
     * the planner's existing behaviour) — prep never forces terrain.
     */
    public static ColumnPlan planColumn(int grade, int cap, ColumnSurvey col, Set<String> whitelist,
                                        boolean registryActive, boolean seedActive) {
        if (col == null) return new ColumnPlan(List.of(), -1, "NO_SURVEY");
        if (col.liquid()) return new ColumnPlan(List.of(), -1, "LIQUID");
        BlockFacts ground = col.factsAt(col.groundTopY());
        if (ground == null || !ground.inOwnClaim())
            return new ColumnPlan(List.of(), -1, "GROUND_PROTECTED");
        if (!groundIsNatural(ground, whitelist, registryActive, seedActive))
            return new ColumnPlan(List.of(), -1, "GROUND_PROTECTED");
        int top = col.groundTopY();
        if (top > grade) {
            int excess = top - grade;
            if (excess > cap) return new ColumnPlan(List.of(), -1, "BEYOND_CAP");
            List<Integer> removals = new ArrayList<>();
            for (int y = top; y > grade; y--) {
                BlockFacts f = col.factsAt(y);
                if (f == null) return new ColumnPlan(removals, -1, removals.isEmpty() ? "SURVEY_GAP" : "PARTIAL_GAP");
                // Cut span is grade+1..top inclusive: removing those
                // blocks leaves the block AT grade as the new surface.
                // The block at grade itself is never in the span.
                if (removalRejection(f, whitelist, registryActive, seedActive) != null)
                    return new ColumnPlan(removals, -1, removals.isEmpty() ? "PROTECTED" : "PARTIAL_PROTECTED");
                removals.add(y);
            }
            return new ColumnPlan(removals, -1, removals.size() == excess ? "CUT" : "PARTIAL_CUT");
        }
        if (top < grade) {
            int deficit = grade - top;
            if (deficit > cap) return new ColumnPlan(List.of(), -1, "BEYOND_CAP");
            return new ColumnPlan(List.of(), grade, "FILL");
        }
        return new ColumnPlan(List.of(), -1, "LEVEL");
    }

    /**
     * Road grade walk: a road's target grade per column, clamped so
     * consecutive columns differ by at most 1 (a walkable ramp).
     * Gentle terrain (every step within 1) passes through unchanged,
     * so a prepped road on calm ground is identical to an unprepped
     * one; only steep steps are smoothed, and planColumn's cap still
     * bounds how much earth actually moves.
     */
    public static int[] roadGrades(int[] groundTops) {
        if (groundTops == null || groundTops.length == 0) return new int[0];
        int[] grades = new int[groundTops.length];
        grades[0] = groundTops[0];
        for (int i = 1; i < groundTops.length; i++) {
            int prev = grades[i - 1];
            grades[i] = Math.max(prev - 1, Math.min(prev + 1, groundTops[i]));
        }
        return grades;
    }

    /**
     * The prep gate. Returns null when site prep may run, else why
     * not. Protection is not optional: with BOTH layers inactive
     * (switched off, or on-but-unavailable) prep disables itself.
     */
    public static String prepDisabledReason(boolean masterOn, boolean factionToggleOn,
                                            boolean registryActive, boolean seedActive) {
        if (!masterOn) return "MASTER_OFF";
        if (!factionToggleOn) return "FACTION_OFF";
        if (!registryActive && !seedActive) return "NO_PROTECTION_LAYER";
        return null;
    }
}
