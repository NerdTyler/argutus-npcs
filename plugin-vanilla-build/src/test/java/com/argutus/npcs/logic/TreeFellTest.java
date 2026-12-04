package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §70.12 (NPCs 1.5.38) — WHOLE-TREE FELLING pins, including the
 * MANDATORY house-2 shape: a tree straddling a roofline inside one
 * claim ⇒ the plan fells it whole (haul = the trunk), nothing
 * outside the claim is touched, and a player-placed log in the
 * same footprint still pends HELD (the classifier pin rides with
 * it — BuildMath is the step's judge, TreeFellMath its feller).
 */
class TreeFellTest {

    private static TreeFellMath.Cell c(String mat) { return new TreeFellMath.Cell(mat, false, true); }
    private static TreeFellMath.Cell placed(String mat) { return new TreeFellMath.Cell(mat, true, true); }
    private static TreeFellMath.Cell outside(String mat) { return new TreeFellMath.Cell(mat, false, false); }

    /** A birch: trunk at (5,10..13,5) on dirt, canopy around the top two logs. Survey includes below-cells. */
    private static Map<String, TreeFellMath.Cell> birch() {
        Map<String, TreeFellMath.Cell> s = new HashMap<>();
        s.put("5,9,5", c("DIRT"));
        for (int y = 10; y <= 13; y++) s.put("5," + y + ",5", c("BIRCH_LOG"));
        for (int y = 12; y <= 14; y++)
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0 && y <= 13) continue;
                s.put((5 + dx) + "," + y + "," + (5 + dz), c("BIRCH_LEAVES"));
            }
        return s;
    }

    // ------------------------------------------------------------ the mandatory house-2 pin

    /**
     * HOUSE-2 SHAPE: the birch leans across a roofline (the step's
     * entry cell is a mid-trunk log at roof height) inside ONE claim.
     * The plan fells the tree WHOLE — every trunk log hauls — and the
     * same footprint's player-placed log pends HELD at the classifier.
     */
    @Test
    void house2ShapeTreeAcrossTheRooflineFellsWhole() {
        var plan = TreeFellMath.plan(birch(), "5,12,5"); // a roofline trunk cell
        assertFalse(plan.protectedTree());
        assertEquals(Set.of("5,10,5", "5,11,5", "5,12,5", "5,13,5"), Set.copyOf(plan.clearLogs()));
        assertEquals(Map.of("BIRCH_LOG", 4), plan.logHaul()); // the logs land in the project chest (shell routes the haul)
        assertFalse(plan.clearLeaves().isEmpty());
        assertTrue(plan.clearLeaves().stream().allMatch(k -> birch().get(k).material().equals("BIRCH_LEAVES")));
        // The player-placed log in the same footprint still pends HELD:
        var d = BuildMath.classify(new BuildMath.CellFacts("OAK_LOG", false, true, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("REGISTRY_PLACED", d.heldReason());
    }

    // ------------------------------------------------------------ the rails

    /** Straddle: the out-of-claim part of the tree is never cleared and never traversed for clearing. */
    @Test
    void straddlingTreeLosesOnlyItsInClaimPart() {
        Map<String, TreeFellMath.Cell> s = new HashMap<>();
        s.put("0,9,0", c("DIRT"));
        s.put("0,10,0", c("OAK_LOG"));       // in-claim trunk base
        s.put("0,11,0", c("OAK_LOG"));       // in-claim trunk
        s.put("1,11,0", outside("OAK_LOG")); // the lean: out of claim
        s.put("1,12,0", outside("OAK_LEAVES"));
        s.put("0,12,0", c("OAK_LEAVES"));
        var plan = TreeFellMath.plan(s, "0,11,0");
        assertEquals(Set.of("0,10,0", "0,11,0"), Set.copyOf(plan.clearLogs()));
        assertFalse(plan.clearLogs().contains("1,11,0"));
        assertFalse(plan.clearLeaves().contains("1,12,0"));
        assertTrue(plan.clearLeaves().contains("0,12,0"));
        assertEquals("STRADDLE", plan.note());
    }

    /** A recorded trunk BASE protects the whole tree — the grown planted sapling. */
    @Test
    void recordedBaseProtectsTheWholeTree() {
        Map<String, TreeFellMath.Cell> s = birch();
        s.put("5,10,5", placed("BIRCH_LOG")); // the sapling's placement record lives at the base cell
        var plan = TreeFellMath.plan(s, "5,12,5");
        assertTrue(plan.protectedTree());
        assertEquals("PLACED_TREE", plan.note());
        assertTrue(plan.clearLogs().isEmpty());
        assertTrue(plan.clearLeaves().isEmpty());
    }

    /** A recorded log mid-trunk is never cleared and never traversed: the tree above it still fells, it stands. */
    @Test
    void recordedMidTrunkLogIsNeverClearedNorTraversed() {
        Map<String, TreeFellMath.Cell> s = birch();
        s.put("5,11,5", placed("BIRCH_LOG"));
        var plan = TreeFellMath.plan(s, "5,13,5"); // entry ABOVE the recorded log
        assertFalse(plan.protectedTree());
        assertFalse(plan.clearLogs().contains("5,11,5"));
        assertTrue(plan.clearLogs().contains("5,13,5"));
        assertTrue(plan.clearLogs().contains("5,12,5"));
        assertFalse(plan.clearLogs().contains("5,10,5")); // below the recorded log: unreachable for clearing
    }

    /** A leaf entry with no trunk in survey clears cell-locally, as §70.3 shipped. */
    @Test
    void leafOnlyEntryClearsCellLocally() {
        Map<String, TreeFellMath.Cell> s = new HashMap<>();
        s.put("2,8,2", c("OAK_LEAVES"));
        s.put("3,8,2", c("OAK_LEAVES"));
        var plan = TreeFellMath.plan(s, "2,8,2");
        assertEquals(java.util.List.of("2,8,2"), plan.clearLeaves());
        assertTrue(plan.clearLogs().isEmpty());
    }

    /** Non-foliage and absent entries are not the feller's business. */
    @Test
    void nonTreeEntryIsNotATree() {
        Map<String, TreeFellMath.Cell> s = new HashMap<>();
        s.put("0,0,0", c("STONE"));
        assertEquals("NOT_A_TREE", TreeFellMath.plan(s, "0,0,0").note());
        assertEquals("NOT_A_TREE", TreeFellMath.plan(s, "9,9,9").note());
    }
}
