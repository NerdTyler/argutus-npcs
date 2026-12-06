package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.TerraformMath.*;

/**
 * §35 (Tyler ruling 2026-11-28 16:40 EST): site-prep protection.
 * The inviolable rules under test: a registry-recorded block is
 * never touched, a seed-differing block is never touched, an
 * UNKNOWN seed verdict protects (never guess-clear), only
 * whitelisted naturals move at all, levelling stops at the cap
 * and at the first protected block, and a planted tree (registry
 * trunk) is a build — the whole tree is protected.
 */
class TerraformMathTest {

    private static final Set<String> WL = DEFAULT_WHITELIST;

    private static BlockFacts facts(String mat, boolean entity, boolean claim, boolean registry, Seed seed) {
        return new BlockFacts(mat, entity, claim, registry, seed);
    }

    /** A plain natural block in own claims, both layers active. */
    private static BlockFacts natural(String mat) {
        return facts(mat, false, true, false, Seed.NATURAL);
    }

    // ------------------------------------------------ the removal predicate

    @Test void naturalWhitelistedBlockClears() {
        assertNull(removalRejection(natural("DIRT"), WL, true, true));
        assertTrue(mayRemove(natural("OAK_LOG"), WL, true, true));
        assertTrue(mayRemove(natural("TERRACOTTA"), WL, true, true));
    }

    @Test void registryHitProtects() {
        BlockFacts placed = facts("DIRT", false, true, true, Seed.NATURAL);
        assertEquals("REGISTRY_PLACED", removalRejection(placed, WL, true, true));
        assertFalse(mayRemove(placed, WL, true, true));
    }

    @Test void seedMismatchProtects() {
        BlockFacts diff = facts("STONE", false, true, false, Seed.DIFFERS);
        assertEquals("SEED_DIFFERS", removalRejection(diff, WL, true, true));
    }

    @Test void oracleUnknownProtects() {
        BlockFacts unknown = facts("STONE", false, true, false, Seed.UNKNOWN);
        assertEquals("SEED_UNKNOWN", removalRejection(unknown, WL, true, true));
        assertFalse(mayRemove(unknown, WL, true, true));
    }

    @Test void layersAbstainWhenInactive() {
        // Seed layer OFF: an UNKNOWN verdict is not consulted; the registry alone decides.
        assertNull(removalRejection(facts("STONE", false, true, false, Seed.UNKNOWN), WL, true, false));
        // ...but a DIFFERS verdict with the layer off also abstains (config choice, documented).
        assertNull(removalRejection(facts("STONE", false, true, false, Seed.DIFFERS), WL, true, false));
        // Registry layer OFF (Core absent): a registry flag is not consulted; seed carries it.
        assertNull(removalRejection(facts("DIRT", false, true, true, Seed.NATURAL), WL, false, true));
    }

    @Test void nonWhitelistedNeverMoves() {
        assertEquals("NOT_WHITELISTED", removalRejection(natural("OAK_PLANKS"), WL, true, true));
        assertEquals("NOT_WHITELISTED", removalRejection(natural("STONE_BRICKS"), WL, true, true));
        assertEquals("NOT_WHITELISTED", removalRejection(natural("IRON_ORE"), WL, true, true));
        assertEquals("NOT_WHITELISTED", removalRejection(natural("STRIPPED_OAK_LOG"), WL, true, true));
        assertEquals("NOT_WHITELISTED", removalRejection(natural("GLASS"), WL, true, true));
    }

    @Test void blockEntityAndNeverRemoveAndClaims() {
        assertEquals("BLOCK_ENTITY", removalRejection(facts("CHEST", true, true, false, Seed.NATURAL), WL, true, true));
        // Even a whitelisted-by-config liquid/bedrock stays untouchable.
        Set<String> reckless = Set.of("WATER", "BEDROCK", "DIRT");
        assertEquals("NEVER_REMOVE", removalRejection(facts("WATER", false, true, false, Seed.NATURAL), reckless, true, true));
        assertEquals("NEVER_REMOVE", removalRejection(facts("BEDROCK", false, true, false, Seed.NATURAL), reckless, true, true));
        assertEquals("OUTSIDE_OWN_CLAIMS", removalRejection(facts("DIRT", false, false, false, Seed.NATURAL), WL, true, true));
        assertEquals("NO_FACTS", removalRejection(null, WL, true, true));
    }

    // ------------------------------------------------ the tree rule

    @Test void naturalTreeClears() {
        assertTrue(treeClearable(natural("OAK_LOG"), natural("GRASS_BLOCK"), WL, true, true));
        assertNull(treeRejection(natural("SPRUCE_LOG"), natural("PODZOL"), WL, true, true));
    }

    @Test void plantedTreeIsProtected() {
        // The trunk base is in the placed-block registry: a player planted this tree.
        BlockFacts plantedTrunk = facts("OAK_LOG", false, true, true, Seed.NATURAL);
        assertEquals("REGISTRY_PLACED", treeRejection(plantedTrunk, natural("GRASS_BLOCK"), WL, true, true));
        assertFalse(treeClearable(plantedTrunk, natural("GRASS_BLOCK"), WL, true, true));
    }

    @Test void seedDifferingTrunkProtectsWholeTree() {
        BlockFacts grownElsewhere = facts("JUNGLE_LOG", false, true, false, Seed.DIFFERS);
        assertEquals("SEED_DIFFERS", treeRejection(grownElsewhere, natural("DIRT"), WL, true, true));
    }

    @Test void treeOnBuildFloorIsProtected() {
        // Trunk is natural, but it stands on a crafted floor: hands off.
        assertEquals("GROUND_NOT_NATURAL", treeRejection(natural("OAK_LOG"), natural("OAK_PLANKS"), WL, true, true));
        // ...or on player-placed dirt.
        assertEquals("GROUND_NOT_NATURAL", treeRejection(natural("OAK_LOG"),
                facts("DIRT", false, true, true, Seed.NATURAL), WL, true, true));
        // A non-log base is not a tree at all.
        assertEquals("NOT_A_TREE", treeRejection(natural("DIRT"), natural("GRASS_BLOCK"), WL, true, true));
    }

    // ------------------------------------------------ levelling plans

    /** Survey with a uniform natural stack from top down span blocks. */
    private static ColumnSurvey column(int top, int span) {
        List<ColumnBlock> stack = new ArrayList<>();
        for (int y = top; y > top - span; y--) stack.add(new ColumnBlock(y, natural(y == top ? "GRASS_BLOCK" : "DIRT")));
        return new ColumnSurvey(0, 0, top, false, stack);
    }

    @Test void levelColumnIsNoOp() {
        ColumnPlan p = planColumn(64, 3, column(64, 4), WL, true, true);
        assertTrue(p.isNoOp());
        assertEquals("LEVEL", p.note());
    }

    @Test void cutWithinCapPlansExactSpan() {
        ColumnPlan p = planColumn(64, 3, column(66, 4), WL, true, true);
        assertEquals(List.of(66, 65), p.removeYs());   // top-first, block AT grade (64) stays
        assertEquals(-1, p.fillToY());
        assertEquals("CUT", p.note());
    }

    @Test void fillWithinCap() {
        ColumnPlan p = planColumn(64, 3, column(62, 4), WL, true, true);
        assertTrue(p.removeYs().isEmpty());
        assertEquals(64, p.fillToY());
        assertEquals("FILL", p.note());
    }

    @Test void beyondCapIsLeftExactlyAsIs() {
        ColumnPlan cut = planColumn(64, 3, column(68, 6), WL, true, true);
        assertTrue(cut.isNoOp());
        assertEquals("BEYOND_CAP", cut.note());
        ColumnPlan fill = planColumn(64, 3, column(60, 6), WL, true, true);
        assertTrue(fill.isNoOp());
        assertEquals("BEYOND_CAP", fill.note());
    }

    @Test void protectedBlockStopsTheDig() {
        // Column top 66, grade 64: y=66 natural, y=65 player-placed.
        List<ColumnBlock> stack = List.of(
                new ColumnBlock(66, natural("GRASS_BLOCK")),
                new ColumnBlock(65, facts("DIRT", false, true, true, Seed.NATURAL)),
                new ColumnBlock(64, natural("DIRT")));
        ColumnPlan p = planColumn(64, 3, new ColumnSurvey(0, 0, 66, false, stack), WL, true, true);
        assertEquals(List.of(66), p.removeYs());       // 66 comes off, the dig stops at 65 — never undermines a protected block
        assertEquals("PARTIAL_PROTECTED", p.note());
    }

    @Test void protectedGroundAndLiquidAndForeignColumnsAreUntouched() {
        List<ColumnBlock> crafted = List.of(new ColumnBlock(64, natural("STONE_BRICKS")));
        assertEquals("GROUND_PROTECTED", planColumn(64, 3, new ColumnSurvey(0, 0, 64, false, crafted), WL, true, true).note());
        assertEquals("LIQUID", planColumn(64, 3, new ColumnSurvey(0, 0, 64, true,
                List.of(new ColumnBlock(64, natural("DIRT")))), WL, true, true).note());
        List<ColumnBlock> foreign = List.of(new ColumnBlock(66, facts("GRASS_BLOCK", false, false, false, Seed.NATURAL)),
                new ColumnBlock(65, facts("DIRT", false, false, false, Seed.NATURAL)),
                new ColumnBlock(64, facts("DIRT", false, false, false, Seed.NATURAL)));
        ColumnPlan p = planColumn(64, 3, new ColumnSurvey(0, 0, 66, false, foreign), WL, true, true);
        assertTrue(p.isNoOp());                        // no cut AND no fill outside own claims
        assertEquals("GROUND_PROTECTED", p.note());
    }

    // ------------------------------------------------ road grades + the gate

    @Test void roadGradeWalkClampsToWalkableRamp() {
        assertArrayEquals(new int[]{64, 64, 64}, roadGrades(new int[]{64, 64, 64}));       // calm ground unchanged
        assertArrayEquals(new int[]{64, 65, 66, 65}, roadGrades(new int[]{64, 70, 66, 60})); // steep steps smoothed to ±1
        assertArrayEquals(new int[]{}, roadGrades(new int[]{}));
        assertArrayEquals(new int[]{70}, roadGrades(new int[]{70}));
    }

    @Test void prepGateMatrix() {
        assertNull(prepDisabledReason(true, true, true, false));    // registry alone carries it
        assertNull(prepDisabledReason(true, true, false, true));    // seed alone carries it (Core absent)
        assertNull(prepDisabledReason(true, true, true, true));
        assertEquals("NO_PROTECTION_LAYER", prepDisabledReason(true, true, false, false)); // protection is not optional
        assertEquals("FACTION_OFF", prepDisabledReason(true, false, true, true));
        assertEquals("MASTER_OFF", prepDisabledReason(false, true, true, true));
    }

    @Test void materialHelpers() {
        assertTrue(isLog("OAK_LOG"));
        assertTrue(isLog("STRIPPED_OAK_LOG"));   // helper is name-shape only; the whitelist is what excludes stripped logs
        assertFalse(isLog("OAK_PLANKS"));
        assertTrue(isLeaves("FLOWERING_AZALEA_LEAVES"));
        assertFalse(isLeaves("OAK_LOG"));
    }
}
