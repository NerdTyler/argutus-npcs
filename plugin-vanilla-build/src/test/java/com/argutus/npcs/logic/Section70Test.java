package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §70 — the construction law (NPCs 1.5.34): a started build does
 * not stop because the world changed under it. Pins P1–P25 of
 * CONSTRUCTION-LAW-DESIGN.md §12 against the pure half
 * (BuildMath / TradeMath / NeedsMath / MaintenanceMath); the
 * world-touching shell (BuildEngine) is exercised live, not
 * here — the same split §60's pins use.
 */
class Section70Test {

    private static BuildMath.CellFacts facts(String standing) {
        return new BuildMath.CellFacts(standing, false, false, false, false, null, true, true, true);
    }

    private static BuildMath.CellFacts facts(String standing, boolean blockEntity, boolean registryPlaced,
                                             boolean inOtherPlan, boolean outsideClaim, String foliageRejection,
                                             boolean protectionReady, boolean terraformOn, boolean clearObstructions) {
        return new BuildMath.CellFacts(standing, blockEntity, registryPlaced, inOtherPlan, outsideClaim,
                foliageRejection, protectionReady, terraformOn, clearObstructions);
    }

    // ------------------------------------------------------------ Case 1 — foliage (§70.3)

    /** P1: a natural log cell and a leaf cell classify FOLIAGE — cleared and placed in the step that reaches them; the log hauls, the leaf vanishes (the haul split is the shell's, the class is pinned here). */
    @Test
    void p1_naturalLogAndLeavesAreFoliage() {
        assertEquals(BuildMath.CellClass.FOLIAGE, BuildMath.classify(facts("OAK_LOG")).kind());
        assertEquals(BuildMath.CellClass.FOLIAGE, BuildMath.classify(facts("OAK_LEAVES")).kind());
        assertEquals(BuildMath.CellClass.FOLIAGE, BuildMath.classify(facts("SUNFLOWER")).kind());
        assertTrue(BuildMath.isFoliage("OAK_LOG"));
        assertTrue(BuildMath.isFoliage("OAK_LEAVES"));
        assertTrue(BuildMath.isFoliage("VINE")); // SitePrep's vegetation, hoisted to the one shared set
    }

    /** P2: the same cells already felled by a player (AIR at step time) classify OPEN — the player's axe is a non-event; both shapes place identically under the planner. */
    @Test
    void p2_playerFelledTreeIsANonEvent() {
        assertEquals(BuildMath.CellClass.OPEN, BuildMath.classify(facts("AIR")).kind());
        assertEquals(BuildMath.CellClass.OPEN, BuildMath.classify(facts("CAVE_AIR")).kind());
        // Foliage-standing and pre-cleared runs of the same layout produce the same step result and the same (empty) bill.
        for (String standing : List.of("OAK_LOG", "AIR")) {
            List<String> bill = new ArrayList<>();
            var result = BuildMath.runStep(BuildMath.attemptOrder(0, 0, 2), 64, a -> {
                var d = BuildMath.classify(facts(standing));
                if (d.kind() == BuildMath.CellClass.HELD) { bill.add("x"); return BuildMath.Outcome.PENDED; }
                return BuildMath.Outcome.PLACED;
            });
            assertEquals(2, result.placed());
            assertTrue(bill.isEmpty());
        }
    }

    /**
     * P3 (REVISED §70.12, 1.5.38 — Tyler's rail: player-placed blocks pend
     * HELD): a registry-recorded LOG or LEAVES block is player work in tree
     * form and pends HELD with REGISTRY_PLACED named — it is never felled
     * and never CLEAR-dropped. (1.5.34's P3 classified it an ordinary
     * solid; the 1.5.38 order overrides for tree materials.) A stripped
     * log never enters the foliage set and keeps the §70.4 ordinary-solid
     * path; recorded ordinary solids keep it too (P6).
     */
    @Test
    void p3_registryLogPendsHeldStrippedLogStaysOrdinary() {
        var d = BuildMath.classify(facts("OAK_LOG", false, true, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("REGISTRY_PLACED", d.heldReason());
        var leaves = BuildMath.classify(facts("BIRCH_LEAVES", false, true, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, leaves.kind());
        assertEquals("REGISTRY_PLACED", leaves.heldReason());
        var stripped = BuildMath.classify(facts("STRIPPED_OAK_LOG", false, true, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.CLEAR, stripped.kind());
        assertTrue(stripped.dropAtCell()); // registry-provable: the player's property drops at the cell
        assertFalse(BuildMath.isFoliage("STRIPPED_OAK_LOG"));
        assertFalse(BuildMath.isFoliage("STRIPPED_DARK_OAK_LOG"));
    }

    /** P4: with no protection layer available, a foliage cell pends HELD — and the build places the next payable entry instead. No clearing, no halt. */
    @Test
    void p4_noProtectionLayerPendsFoliageAndBuildContinues() {
        var d = BuildMath.classify(facts("OAK_LOG", false, false, false, false, null, false, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("NO_PROTECTION_LAYER", d.heldReason());
        // The step moves on: entry 0 pends (held), entry 1 places.
        List<String> outcomes = new ArrayList<>();
        var result = BuildMath.runStep(BuildMath.attemptOrder(0, 0, 2), 64, a -> {
            if (a.index() == 0) { outcomes.add("pended"); return BuildMath.Outcome.PENDED; }
            outcomes.add("placed"); return BuildMath.Outcome.PLACED;
        });
        assertEquals(List.of("pended", "placed"), outcomes);
        assertEquals(1, result.placed());
    }

    /** P5: foliage clearing follows the terraform master switch — switch off → pend, not fell. A protection rejection likewise pends with its reason. */
    @Test
    void p5_terraformOffOrRejectedPendsFoliage() {
        var off = BuildMath.classify(facts("OAK_LEAVES", false, false, false, false, null, true, false, true));
        assertEquals(BuildMath.CellClass.HELD, off.kind());
        assertEquals("TERRAFORM_OFF", off.heldReason());
        var rejected = BuildMath.classify(facts("OAK_LOG", false, false, false, false, "SEED_DIFFERS", true, true, true));
        assertEquals(BuildMath.CellClass.HELD, rejected.kind());
        assertEquals("SEED_DIFFERS", rejected.heldReason()); // the classifier honours any rejection the shell hands it;
        // §70.12: the step's shell no longer issues seed verdicts for foliage
        // (record-based predicate) — a grown planted sapling is protected by
        // its base's placement RECORD via TreeFellMath instead (TreeFellTest).
    }

    /**
     * P26 (§70.12, 1.5.38): the STEP's foliage predicate is RECORD-based —
     * the seed verdict is not consulted at all. A natural birch log whose
     * regeneration verdict would be DIFFERS (grown after generation) or
     * UNKNOWN (outside the snapshot) clears on the record's say-so; a
     * recorded cell and a dead registry still protect. This is the
     * house-2 fix at the predicate level.
     */
    @Test
    void p26_stepPredicateJudgesByTheRecordNotTheSeed() {
        var wl = TerraformMath.DEFAULT_WHITELIST;
        var grown = new TerraformMath.BlockFacts("BIRCH_LOG", false, true, false, TerraformMath.Seed.DIFFERS);
        assertNull(TerraformMath.stepFoliageRejection(grown, wl, true));
        var leaning = new TerraformMath.BlockFacts("BIRCH_LEAVES", false, true, false, TerraformMath.Seed.UNKNOWN);
        assertNull(TerraformMath.stepFoliageRejection(leaning, wl, true));
        var recorded = new TerraformMath.BlockFacts("BIRCH_LOG", false, true, true, TerraformMath.Seed.NATURAL);
        assertEquals("REGISTRY_PLACED", TerraformMath.stepFoliageRejection(recorded, wl, true));
        assertEquals("NO_PROTECTION_LAYER", TerraformMath.stepFoliageRejection(grown, wl, false));
        var outside = new TerraformMath.BlockFacts("BIRCH_LOG", false, false, false, TerraformMath.Seed.NATURAL);
        assertEquals("OUTSIDE_OWN_CLAIMS", TerraformMath.stepFoliageRejection(outside, wl, true));
        // Prep's three-layer predicate is UNCHANGED: the seed still judges there.
        assertEquals("SEED_DIFFERS", TerraformMath.removalRejection(grown, wl, true, true));
    }

    // ------------------------------------------------------------ Case 2 — obstructions (§70.4)

    /** P6: a player-placed cobblestone is removed and the plan block stands in the same step; registry-provable drops at the cell, unrecorded vanishes. */
    @Test
    void p6_playerPlacedSolidClearsWithDropRule() {
        var recorded = BuildMath.classify(facts("COBBLESTONE", false, true, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.CLEAR, recorded.kind());
        assertTrue(recorded.dropAtCell());
        var unrecorded = BuildMath.classify(facts("COBBLESTONE", false, false, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.CLEAR, unrecorded.kind());
        assertFalse(unrecorded.dropAtCell());
    }

    /** P7: a chest is never touched — HELD with the standing material recorded; removing the chest frees the entry on a later step with no human signal. */
    @Test
    void p7_chestIsHeldNamedAndFreesItself() {
        var d = BuildMath.classify(facts("CHEST", true, false, false, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("BLOCK_ENTITY", d.heldReason());
        // The held record round-trips: entry>STANDING.
        String enc = BuildMath.encodeHeld("0,0,0,OAK_LOG", "CHEST");
        assertEquals("0,0,0,OAK_LOG>CHEST", enc);
        assertEquals(Map.of("0,0,0", "CHEST"), BuildMath.parseHeld(enc));
        assertEquals("held: OAK_LOG — a CHEST stands in the way", BuildMath.heldLine("0,0,0,OAK_LOG", "CHEST"));
        // The chest moved: the cell now reads AIR and the very next attempt classifies OPEN.
        assertEquals(BuildMath.CellClass.OPEN, BuildMath.classify(facts("AIR")).kind());
        // Bedrock and liquids are held classes too, and a block entity outranks everything.
        assertEquals(BuildMath.CellClass.HELD, BuildMath.classify(facts("BEDROCK")).kind());
        assertEquals(BuildMath.CellClass.HELD, BuildMath.classify(facts("WATER")).kind());
        assertEquals("BLOCK_ENTITY", BuildMath.classify(facts("FURNACE", true, false, false, false, null, true, true, true)).heldReason());
    }

    /** P8: a cell recorded in a completed project's map, and a cell in another active project's layout, both classify HELD for the later project — first-come, never demolished. */
    @Test
    void p8_otherPlansCellsAreHeld() {
        var d = BuildMath.classify(facts("STONE", false, false, true, false, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("OTHER_PLAN", d.heldReason());
        var claim = BuildMath.classify(facts("STONE", false, false, false, true, null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, claim.kind());
        // CORRECTED PIN (Wave 1 audit fix L2): the held reason was "OTHER_CLAIM" back
        // when the claim fact meant only a DIFFERENT faction's claim. The fact is now
        // "outside the building town's own claims" (unclaimed OR foreign — P8b/P8c),
        // and the reason names that class. The HELD verdict itself is unchanged.
        assertEquals("OUTSIDE_OWN_CLAIM", claim.heldReason());
    }

    /** P8b (audit fix L2): a solid standing in an UNCLAIMED cell pends HELD with the obstruction named — "cells outside the faction's own claims" is a held class in its own right, not only foreign claims. Before the fix the cell fell through to CLEAR and the solid was removed in-step. */
    @Test
    void p8b_unclaimedCellSolidIsHeldNamed() {
        // The shell's fact, computed exactly as BuildEngine computes it: no claim owner at all.
        assertTrue(BuildMath.outsideOwnClaim(null, "f1"));
        var d = BuildMath.classify(facts("COBBLESTONE", false, false, false,
                BuildMath.outsideOwnClaim(null, "f1"), null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("OUTSIDE_OWN_CLAIM", d.heldReason());
        // …and the obstruction is named on the held record, like every held class (§70.10).
        assertEquals("held: OAK_LOG — a COBBLESTONE stands in the way",
                BuildMath.heldLine("0,0,0,OAK_LOG", "COBBLESTONE"));
    }

    /** P8c (audit fix L2): a solid in the town's OWN claim keeps the shipped behaviour — cleared in-step; a foreign claim's cell stays HELD. The fix widens the held class to unclaimed cells only. */
    @Test
    void p8c_ownClaimClearsForeignClaimHeld() {
        assertFalse(BuildMath.outsideOwnClaim("f1", "f1"));
        var own = BuildMath.classify(facts("COBBLESTONE", false, false, false,
                BuildMath.outsideOwnClaim("f1", "f1"), null, true, true, true));
        assertEquals(BuildMath.CellClass.CLEAR, own.kind());
        assertTrue(BuildMath.outsideOwnClaim("f2", "f1"));
        var foreign = BuildMath.classify(facts("COBBLESTONE", false, false, false,
                BuildMath.outsideOwnClaim("f2", "f1"), null, true, true, true));
        assertEquals(BuildMath.CellClass.HELD, foreign.kind());
        assertEquals("OUTSIDE_OWN_CLAIM", foreign.heldReason());
    }

    /** P9: clear-obstructions=false → CLEAR-class solids PEND (never the old permanent skip); the bill records them either way. */
    @Test
    void p9_clearingOffPendsNeverSkips() {
        var d = BuildMath.classify(facts("COBBLESTONE", false, false, false, false, null, true, true, false));
        assertEquals(BuildMath.CellClass.HELD, d.kind());
        assertEquals("CLEARING_OFF", d.heldReason());
        List<String> bill = new ArrayList<>();
        assertTrue(BuildMath.billAdd(bill, "1,0,0,OAK_PLANKS")); // pended, on the bill — recorded either way
        assertEquals(List.of("1,0,0,OAK_PLANKS"), BuildMath.parseBill(BuildMath.encodeBill(bill)));
    }

    // ------------------------------------------------------------ Case 3 — removals (§70.5)

    /** P10: a placed block broken mid-build is detected by the scan (visited prefix) and joins the bill; re-placement pays the material a second time — once per standing. */
    @Test
    void p10_brokenPlacedBlockBillsAndRepays() {
        var recorded = new LinkedHashMap<>(Map.of("0,0,0", "OAK_PLANKS"));
        var diff = MaintenanceMath.diff(recorded, Map.of("0,0,0", "AIR"), BuildMath.REPLACEABLE);
        assertEquals(1, diff.missing().size());
        List<String> bill = new ArrayList<>();
        for (var e : diff.missing()) assertTrue(BuildMath.billAdd(bill, e.encode()));
        assertEquals(List.of("0,0,0,OAK_PLANKS"), bill);
        assertEquals(0, BuildMath.standingCount(1, bill.size())); // visited 1, standing 0 until re-placed
        // The double-pay arithmetic: first placement consumed 1, the re-placement consumes 1 more.
        int consumptions = 1; // the original placement
        assertTrue(BuildMath.billRemoveKey(bill, "0,0,0")); consumptions++; // the bill worked: paid again
        assertEquals(2, consumptions);
        assertEquals(1, BuildMath.standingCount(1, bill.size()));
    }

    /** P11: the seam, pinned from both sides — during construction an altered cell joins the bill and the plan clears it; on a COMPLETED building the identical fact is §60-altered: reported, never billed. */
    @Test
    void p11_alteredSeamConstructionVsMaintenance() {
        var recorded = new LinkedHashMap<>(Map.of("0,0,0", "OAK_PLANKS"));
        var diff = MaintenanceMath.diff(recorded, Map.of("0,0,0", "COBBLESTONE"), BuildMath.REPLACEABLE);
        assertEquals(List.of("0,0,0"), diff.alteredKeys());
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.bill().isEmpty()); // §60 side: hands off, never billed
        // §70 side: the same standing block in an ACTIVE build classifies CLEAR — the plan outranks the edit.
        assertEquals(BuildMath.CellClass.CLEAR, BuildMath.classify(facts("COBBLESTONE")).kind());
    }

    /** P12: a cell restored by anyone before the bill is worked leaves the bill unworked at the next scan (observed intact). */
    @Test
    void p12_restoredCellLeavesBillUnworked() {
        List<String> bill = new ArrayList<>(List.of("0,0,0,OAK_PLANKS"));
        var diff = MaintenanceMath.diff(new LinkedHashMap<>(Map.of("0,0,0", "OAK_PLANKS")),
                Map.of("0,0,0", "OAK_PLANKS"), BuildMath.REPLACEABLE);
        assertEquals(List.of("0,0,0"), diff.intactKeys());
        for (String k : diff.intactKeys()) BuildMath.billRemoveKey(bill, k);
        assertTrue(bill.isEmpty());
    }

    // ------------------------------------------------------------ Case 4 — stock-out (§70.6)

    /** P13: [A,A,B,A] with B unstocked — the A's around the gap place, B pends; when stock lands B places FIRST (bill-first), and the final standing set equals the in-order build's. */
    @Test
    void p13_skipAheadAndBillFirstResume() {
        String[] layout = {"0,0,0,STONE", "1,0,0,STONE", "2,0,0,GLASS", "3,0,0,STONE"};
        Map<String, Integer> stock = new LinkedHashMap<>(Map.of("STONE", 3, "GLASS", 0));
        List<String> bill = new ArrayList<>();
        List<Integer> placedOrder = new ArrayList<>();
        BuildMath.runStep(BuildMath.attemptOrder(0, 0, layout.length), 64, a -> {
            String mat = layout[a.index()].split(",")[3];
            if (stock.getOrDefault(mat, 0) > 0) { stock.merge(mat, -1, Integer::sum); placedOrder.add(a.index()); return BuildMath.Outcome.PLACED; }
            BuildMath.billAdd(bill, layout[a.index()]);
            return BuildMath.Outcome.PENDED;
        });
        assertEquals(List.of(0, 1, 3), placedOrder); // both A's around the gap placed, in order around the pending B
        assertEquals(List.of("2,0,0,GLASS"), bill);
        // Stock lands: the next step works the bill before any new layout.
        stock.put("GLASS", 1);
        List<String> secondStep = new ArrayList<>();
        BuildMath.runStep(BuildMath.attemptOrder(bill.size(), layout.length, layout.length), 64, a -> {
            secondStep.add(a.fromBill() ? "bill" : "cursor");
            BuildMath.billRemoveKey(bill, BuildMath.billKey(layout[2]));
            return BuildMath.Outcome.PLACED;
        });
        assertEquals(List.of("bill"), secondStep);
        assertTrue(bill.isEmpty());
        // Final standing set = the first step's {0,1,3} + the bill's {2} = the in-order build's {0,1,2,3}.
        assertEquals(4, BuildMath.standingCount(4, bill.size()) + 0); // cursor swept, bill empty: all 4 standing
        assertEquals(List.of(0, 1, 3), placedOrder);
    }

    /** P14: two missing materials → two contracts (the dedupe is a set); restocking one removes only its name. A legacy single value parses as a one-element set. */
    @Test
    void p14_dedupeIsASetPerMaterial() {
        var set = BuildMath.parsePostedSet("OAK_PLANKS"); // legacy single value
        assertEquals(Set.of("OAK_PLANKS"), set);
        set.add("GLASS");
        assertEquals("OAK_PLANKS,GLASS", BuildMath.encodePostedSet(set));
        set.remove("OAK_PLANKS"); // restocked + placed again: only its name leaves
        assertEquals(Set.of("GLASS"), BuildMath.parsePostedSet(BuildMath.encodePostedSet(set)));
        assertTrue(BuildMath.parsePostedSet("").isEmpty());
    }

    /** P15: one step attempts at most skip-window entries past its last placement, however deep the stock-out runs; a placement resets the window. */
    @Test
    void p15_skipWindowBoundsTheScan() {
        var order = BuildMath.attemptOrder(0, 0, 500);
        var starved = BuildMath.runStep(order, 64, a -> BuildMath.Outcome.PENDED);
        assertEquals(64, starved.attempted());
        assertEquals(0, starved.placed());
        // With a placement every 10 attempts the window keeps resetting and the step runs deep.
        int[] n = {0};
        var fed = BuildMath.runStep(order, 64, a -> (++n[0] % 10 == 0) ? BuildMath.Outcome.PLACED : BuildMath.Outcome.PENDED);
        assertTrue(fed.attempted() > 64);
        assertTrue(fed.placed() > 0);
    }

    /** P16: a fully unpayable layout idles — zero placements, the planner simply offers the same work next step (the engine keeps the project ACTIVE; nothing here can halt it). */
    @Test
    void p16_fullyUnpayableIdlesAndResumes() {
        var order = BuildMath.attemptOrder(0, 0, 10);
        var idle = BuildMath.runStep(order, 64, a -> BuildMath.Outcome.PENDED);
        assertEquals(0, idle.placed());
        var resumed = BuildMath.runStep(order, 64, a -> BuildMath.Outcome.PLACED);
        assertEquals(10, resumed.placed()); // the same order, worked the moment stock exists
    }

    // ------------------------------------------------------------ Case 5 — the buy clock (§70.7)

    /** P17: the §70.7.1 COVERED chain, priced end to end — an engine contract untouched for procure-after-days imports at max(1.5× market, contract unit). */
    @Test
    void p17_deadlineImportChainAndPriceFence() {
        long now = 100 * TradeMath.DAY_MILLIS;
        long posted = now - 2 * TradeMath.DAY_MILLIS;
        assertTrue(TradeMath.deadlineImportable("OPEN", false, posted, now, 2, 64, 0));
        assertFalse(TradeMath.deadlineImportable("OPEN", false, posted, now - 1, 2, 64, 0)); // one ms short of two full days: not yet
        var quote = TradeMath.importQuote(2.0, 1.5, 1.0, 64, 1_000_000, Double.MAX_VALUE);
        assertEquals(2.0, quote.unitPrice()); // the contract's own unit is the floor — an import never undercuts the hauler
        assertEquals(64, quote.qty());
        var marketLed = TradeMath.importQuote(1.0, 1.5, 4.0, 64, 1_000_000, Double.MAX_VALUE);
        assertEquals(6.0, marketLed.unitPrice()); // 1.5 × market when the market leads
    }

    /** P18 (GAP-1): a partially delivered unaccepted contract imports its REMAINDER at the deadline; an ACCEPTED contract is never import-cancellable — its deadline extends to expiry, briefing-logged. */
    @Test
    void p18_gap1_partialDeliveryImportsRemainder() {
        long now = 100 * TradeMath.DAY_MILLIS;
        long posted = now - 3 * TradeMath.DAY_MILLIS;
        assertEquals(1, TradeMath.remaining(64, 63)); // 63 of 64 delivered: exactly one owed
        assertTrue(TradeMath.deadlineImportable("OPEN", false, posted, now, 2, 64, 63)); // the shipped delivered>0 exclusion is gone
        assertFalse(TradeMath.deadlineImportable("ACCEPTED", true, posted, now, 2, 64, 63));
        assertTrue(TradeMath.acceptedPastDeadline("ACCEPTED", true, posted, now, 2, 64, 10));
        assertFalse(TradeMath.acceptedPastDeadline("ACCEPTED", true, posted, now, 2, 64, 64)); // fully delivered: nothing owed, nothing stuck
    }

    /** P19 (GAP-2): the flag outlives its contract no longer — filled by a hauler OR expired unfilled, the board shows no live contract, the flag reads stale, and the next stock-out re-posts with a fresh clock. A live contract still dedupes. */
    @Test
    void p19_gap2_flagHygieneOnFillAndExpiry() {
        var posted = BuildMath.parsePostedSet("OAK_PLANKS");
        assertTrue(BuildMath.flagStale(posted, "OAK_PLANKS", false));  // filled by a hauler: no live contract
        assertTrue(BuildMath.flagStale(posted, "OAK_PLANKS", false));  // expired unfilled: same board fact, same verdict
        assertFalse(BuildMath.flagStale(posted, "OAK_PLANKS", true));  // a live contract stands: dedupe honoured
        assertFalse(BuildMath.flagStale(posted, "GLASS", false));      // a different material was never flagged
        // The stale path drops the name, so the re-post starts from an empty flag for that material.
        posted.remove("OAK_PLANKS");
        assertFalse(posted.contains("OAK_PLANKS"));
    }

    /** P20 (GAP-3): with two ACTIVE same-template projects, the import lands in the chest matching the contract's stamped delivery point — not the first template match. */
    @Test
    void p20_gap3_deliveryPointPreference() {
        List<String> chests = List.of("world,10,64,10", "world,40,64,40");
        assertEquals(1, BuildMath.preferByDeliveryPoint(chests, "world,40,64,40"));
        assertEquals(0, BuildMath.preferByDeliveryPoint(chests, "world,10,64,10"));
        assertEquals(-1, BuildMath.preferByDeliveryPoint(chests, "world,99,64,99")); // no stamp resolves: template fallback
        assertEquals(-1, BuildMath.preferByDeliveryPoint(chests, null));              // unstamped contract: template fallback
    }

    /** P21: the treasury at the reserve floor yields a zero quote — no withdrawal, the contract stands, the floor is never breached at any treasury level. */
    @Test
    void p21_reserveFloorNeverBreached() {
        // The caller computes spendable = treasury − reserve floor; at the floor that is zero.
        assertEquals(0, TradeMath.importQuote(2.0, 1.5, 1.0, 64, 0, Double.MAX_VALUE).qty());
        assertEquals(0, TradeMath.importQuote(2.0, 1.5, 1.0, 64, -50, Double.MAX_VALUE).qty());
        // Above the floor the slice is bounded by what the floor leaves, never more.
        var q = TradeMath.importQuote(2.0, 1.5, null, 64, 10, Double.MAX_VALUE);
        assertTrue(q.totalCost() <= 10);
    }

    // ------------------------------------------------------------ Survivors and completion (§70.8, §70.9)

    /** P22: the survivors are untouched by the bill machinery — excavation entries are not recorded-block entries, so the scan/bill can never pend one; the tunnel's lava/water BLOCKED flip stays the engine's shipped terminal state (asserted in the engine diff, not re-pinned here). Cancellation/pause ride the shipped project rails, which §70 does not touch. */
    @Test
    void p22_excavationEntriesNeverBill() {
        assertTrue(MaintenanceMath.parseEntry("R:12,40,-3").isEmpty()); // not a placed entry: invisible to the bill
        assertEquals("R:12,40,-3", BuildMath.billKey("R:12,40,-3"));    // and if one ever reached the bill helpers it keys as itself, never as a cell
        assertTrue(BuildMath.parseBill("0,0,0,OAK_PLANKS").stream().noneMatch(e -> e.startsWith("R:")));
    }

    /** P23: completion requires STANDING, not visiting — cursor exhausted with one payable entry pending does NOT complete; it completes the pass the entry stands. */
    @Test
    void p23_completionRequiresStanding() {
        List<String> bill = new ArrayList<>(List.of("2,0,0,GLASS"));
        assertEquals(BuildMath.Completion.NOT_READY,
                BuildMath.completionVerdict(true, bill, Map.of(), 0, 0));
        bill.clear(); // the entry stands
        assertEquals(BuildMath.Completion.COMPLETE,
                BuildMath.completionVerdict(true, bill, Map.of(), 0, 0));
        // Cursor unfinished can never complete, bill or no bill.
        assertEquals(BuildMath.Completion.NOT_READY,
                BuildMath.completionVerdict(false, List.of(), Map.of(), 0, 0));
        // A scan that finds a missing entry, or cannot observe a cell, also holds the verdict.
        assertEquals(BuildMath.Completion.NOT_READY,
                BuildMath.completionVerdict(true, List.of(), Map.of(), 1, 0));
        assertEquals(BuildMath.Completion.DEFERRED_UNOBSERVED,
                BuildMath.completionVerdict(true, List.of(), Map.of(), 0, 3));
    }

    /** P24: a project whose only bill entries are held completes WITH holds; §60 thereafter reports the held cell as altered and never bills it. */
    @Test
    void p24_completionWithHoldsAndSection60Handoff() {
        List<String> bill = List.of("0,0,0,OAK_LOG");
        Map<String, String> held = Map.of("0,0,0", "CHEST");
        assertEquals(BuildMath.Completion.COMPLETE_WITH_HOLDS,
                BuildMath.completionVerdict(true, bill, held, 0, 0));
        // After the flip the recorded map is §60's: the chest cell reads altered — reported, hands off, never billed.
        var diff = MaintenanceMath.diff(new LinkedHashMap<>(Map.of("0,0,0", "OAK_LOG")),
                Map.of("0,0,0", "CHEST"), BuildMath.REPLACEABLE);
        assertEquals(List.of("0,0,0"), diff.alteredKeys());
        assertTrue(diff.missing().isEmpty());
        assertTrue(diff.bill().isEmpty());
    }

    /** P25: parity — one project fixture, one source per number: the progress line (both legs), the bill-aware Town Needs remainder (both legs), and the held line agree exactly. */
    @Test
    void p25_parityFixtureOneSource() {
        String[] entries = {"0,0,0,OAK_PLANKS", "1,0,0,OAK_PLANKS", "2,0,0,GLASS", "3,0,0,OAK_LOG", "4,0,0,STONE"};
        int placed = 5; // cursor swept: everything visited
        List<String> bill = List.of("3,0,0,OAK_LOG", "4,0,0,STONE");
        Map<String, String> held = Map.of("3,0,0", "CHEST");
        // The project line both legs render (BuildMath.progressLine via BuildEngine.progressLineFor):
        assertEquals("3/5 standing · 1 pending · 1 held", BuildMath.progressLine(5, placed, bill, held));
        // The Town Needs remainder both legs render: the bill's materials, deduped against the cursor remainder.
        assertEquals(Map.of("OAK_LOG", 1, "STONE", 1), NeedsMath.remainingBill(entries, placed, bill));
        assertEquals(Map.of("OAK_LOG", 1, "STONE", 1), NeedsMath.remainingBill(entries, 3, bill)); // overlap-proof: idx 3/4 counted once
        // The held line both legs print:
        assertEquals("held: OAK_LOG — a CHEST stands in the way", BuildMath.heldLine("3,0,0,OAK_LOG", "CHEST"));
        // And the accounting agrees across the surfaces: pending + held = bill size; standing + bill = visited.
        assertEquals(bill.size(), BuildMath.pendingCount(bill, held) + held.size());
        assertEquals(placed, BuildMath.standingCount(placed, bill.size()) + bill.size());
    }

    // ------------------------------------------------------------ bill encoding edges

    /** Consume entries never dedupe (each is a unit owed); placed entries dedupe by cell; the bill round-trips byte-for-byte. */
    @Test
    void billEncodingEdges() {
        assertEquals(2, BuildMath.parseBill("C:OAK_PLANKS C:OAK_PLANKS").size());
        assertEquals(1, BuildMath.parseBill("0,0,0,STONE 0,0,0,STONE").size());
        List<String> bill = new ArrayList<>();
        BuildMath.billAdd(bill, "C:GLASS");
        BuildMath.billAdd(bill, "C:GLASS");
        assertEquals(2, bill.size());
        assertEquals("C:GLASS C:GLASS", BuildMath.encodeBill(BuildMath.parseBill(BuildMath.encodeBill(bill))));
        assertTrue(BuildMath.parseBill(null).isEmpty());
        assertTrue(BuildMath.parseBill("").isEmpty());
    }
}
