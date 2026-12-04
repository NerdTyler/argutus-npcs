package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The construction law (SPEC §70, NPCs 1.5.34) — Tyler's order
 * 2026-11-29 18:25 EST: "once started let it continue even if
 * players build something or remove something, especially if
 * its just a tree or bush or something."
 *
 * A started build does not stop because the world changed under
 * it. This class is the pure half of that law — the cell
 * classifier, the step scan planner, the construction-bill
 * bookkeeping, the completion judge, and the shared readout
 * strings — while build/BuildEngine keeps the world-touching
 * shell, exactly the MaintenanceMath/BuildEngine split of §60.
 * Bukkit-free: materials are names, cells are layout entries.
 *
 * THE MODEL: the persisted {@code placed} counter stays the
 * high-water cursor (entries before it have been VISITED); the
 * construction bill ({@code pending-blocks}) holds entries
 * visited but not standing — skipped, unpayable, or knocked out
 * after placement; {@code held-entries} is the bill's annotated
 * subset the builder's hands are off, each recorded
 * {@code entry>STANDING} so the readout can name what stands in
 * the way. Completion is all entries STANDING, not all visited.
 */
public final class BuildMath {
    private BuildMath() {}

    // ------------------------------------------------------------ the foliage set (§70.3)

    /** The engine's long-standing place-into set (mirrors BuildEngine.REPLACEABLE — air + light vegetation a placement may simply overwrite). */
    public static final Set<String> REPLACEABLE = Set.of("AIR", "CAVE_AIR", "SHORT_GRASS", "TALL_GRASS",
            "FERN", "LARGE_FERN", "SNOW", "DEAD_BUSH", "DANDELION", "POPPY", "OXEYE_DAISY", "AZURE_BLUET");

    /** Unbreakables: bedrock and its kin — never cleared, never placed through (§70.4 HELD). */
    public static final Set<String> UNBREAKABLE = Set.of("BEDROCK");

    /** Liquids: nothing can be placed into a cell a liquid stands in (§70.4 HELD). */
    public static final Set<String> LIQUIDS = Set.of("WATER", "LAVA");

    /**
     * THE foliage set, one definition shared by SitePrep and the
     * build step (§70.3): everything in REPLACEABLE ∪ SitePrep's
     * vegetation list (hoisted to TerraformMath.VEGETATION) ∪
     * every natural log/leaves material in TerraformMath's
     * whitelist. Stripped logs are NOT foliage — an axe made
     * them; they are player work and classify as ordinary solids.
     */
    public static boolean isFoliage(String material) {
        if (material == null) return false;
        if (REPLACEABLE.contains(material) || TerraformMath.VEGETATION.contains(material)) return true;
        return (TerraformMath.isLog(material) || TerraformMath.isLeaves(material))
                && TerraformMath.DEFAULT_WHITELIST.contains(material);
    }

    // ------------------------------------------------------------ the cell classifier (§70.4)

    /** What the builder may do with the block standing in a layout cell. */
    public enum CellClass {
        /** Air / light vegetation: place directly. */
        OPEN,
        /** Natural foliage: clear cell-locally under the protection predicate, haul logs, place in the same step. */
        FOLIAGE,
        /** An ordinary solid: remove it and place in the same step (registry-provable player work drops at the cell). */
        CLEAR,
        /** Hands off: the entry pends on the bill WITH the obstruction named. Never a halt, never a silent skip. */
        HELD
    }

    /**
     * Everything the classifier needs to know about one cell.
     *
     * @param standing           the material standing in the cell now
     * @param blockEntity        the standing block is a TileState (chest, furnace, sign...) — never touched
     * @param registryPlaced     ArgutusCore's registry proves a player placed the standing block
     * @param inOtherPlan        the cell is recorded in a COMPLETED project's block map or another ACTIVE project's layout
     * @param outsideOwnClaim    the cell does NOT stand in the building town's own faction's claim —
     *                           unclaimed, or another faction's (§70.4 held class: cells outside the
     *                           faction's own claims; see {@link #outsideOwnClaim(String, String)})
     * @param foliageRejection   TerraformMath.removalRejection's verdict for the cell when it is foliage
     *                           (null = clearable); the shell computes it so this class stays Bukkit-free
     * @param protectionReady    at least one protection layer can judge foliage (prep's posture: protection is not optional)
     * @param terraformOn        the terraform master switch + the faction's own toggle both allow clearing
     * @param clearObstructions  the §70.4 master switch (building.clear-obstructions)
     */
    public record CellFacts(String standing, boolean blockEntity, boolean registryPlaced, boolean inOtherPlan,
                            boolean outsideOwnClaim, String foliageRejection, boolean protectionReady,
                            boolean terraformOn, boolean clearObstructions) {}

    /**
     * The claim fact the shell threads into the classifier (§70.4,
     * audit fix, 1.5.34 wave): a cell is OUTSIDE the building
     * town's own claims when NO faction owns it (unclaimed) or a
     * DIFFERENT faction does — the design's held classes name
     * "cells outside the faction's own claims", not only foreign
     * ones. Only a cell standing in the town's own faction's claim
     * is inside. (Before the fix the shell threaded only the
     * foreign case, so an unclaimed cell fell through to
     * FOLIAGE/CLEAR/OPEN and a player-placed solid there was
     * removed in-step instead of pending HELD.)
     */
    public static boolean outsideOwnClaim(String claimOwnerFactionId, String buildingFactionId) {
        return claimOwnerFactionId == null || !claimOwnerFactionId.equals(buildingFactionId);
    }

    /** The classifier's verdict: the class, whether a removed obstruction drops at the cell, and the held reason when HELD. */
    public record ClearDecision(CellClass kind, boolean dropAtCell, String heldReason) {
        static ClearDecision of(CellClass k) { return new ClearDecision(k, false, null); }
        static ClearDecision held(String reason) { return new ClearDecision(CellClass.HELD, false, reason); }
    }

    /**
     * Classify the block standing in a layout cell (§70.3/§70.4).
     * The held classes are exhaustive and checked first — a block
     * entity, an unbreakable, a liquid, another plan's cell, or a
     * cell outside the faction's own claims (unclaimed or another
     * faction's) is NEVER cleared, whatever else is true of it. Foliage clears only through the
     * protection predicate: any doubt (no layer, terraform off, a
     * rejection, a registry record) takes it OUT of the foliage
     * path — a registry-proved log is player work and falls to
     * the ordinary-solid rule, every other doubt pends as held.
     */
    public static ClearDecision classify(CellFacts f) {
        if (f == null || f.standing() == null) return ClearDecision.held("NO_FACTS");
        String s = f.standing();
        if (REPLACEABLE.contains(s)) return ClearDecision.of(CellClass.OPEN);
        if (f.blockEntity()) return ClearDecision.held("BLOCK_ENTITY");
        if (LIQUIDS.contains(s)) return ClearDecision.held("LIQUID");
        if (UNBREAKABLE.contains(s)) return ClearDecision.held("UNBREAKABLE");
        if (f.inOtherPlan()) return ClearDecision.held("OTHER_PLAN");
        if (f.outsideOwnClaim()) return ClearDecision.held("OUTSIDE_OWN_CLAIM");
        // §70.12 (1.5.38): a registry-recorded LOG or LEAVES block is
        // player work in tree form — it pends HELD, obstruction named
        // (Tyler's rail: player-placed blocks pend; the natural-foliage
        // widening never touches a recorded cell). §35's tree rule
        // carried into the step. Ordinary recorded solids (stone,
        // planks, stripped logs) keep the §70.4 CLEAR path below.
        if (f.registryPlaced() && (TerraformMath.isLog(s) || TerraformMath.isLeaves(s))
                && TerraformMath.DEFAULT_WHITELIST.contains(s)) {
            return ClearDecision.held("REGISTRY_PLACED");
        }
        if (isFoliage(s) && !f.registryPlaced()) {
            if (!f.terraformOn()) return ClearDecision.held("TERRAFORM_OFF");
            if (!f.protectionReady()) return ClearDecision.held("NO_PROTECTION_LAYER");
            if (f.foliageRejection() != null) return ClearDecision.held(f.foliageRejection());
            return ClearDecision.of(CellClass.FOLIAGE);
        }
        // An ordinary solid (including registry-proved player work and stripped logs):
        // the plan outranks the edit while the build is young — unless the switch says pend.
        if (!f.clearObstructions()) return ClearDecision.held("CLEARING_OFF");
        return new ClearDecision(CellClass.CLEAR, f.registryPlaced(), null);
    }

    // ------------------------------------------------------------ the step scan planner (§70.2/§70.6)

    /** One attempt a step may make: a bill entry (by bill index) or a cursor entry (by layout index). */
    public record Attempt(boolean fromBill, int index) {}

    /** The outcome of one attempt, reported back to the planner. */
    public enum Outcome {
        /** A block was placed / a consume entry paid: the step's placement is spent and the window resets. */
        PLACED,
        /** The entry joined (or stayed on) the bill — unpayable, obstructed, held, unobserved: the scan moves on. */
        PENDED,
        /** The entry needed no work (already standing): resolved without a placement. */
        RESOLVED
    }

    /** The handler the engine supplies: perform one attempt against the world. */
    public interface AttemptHandler { Outcome attempt(Attempt a); }

    /** What one step did: attempts made, placements made. */
    public record StepResult(int attempted, int placed) {}

    /**
     * The attempt order for one step: the construction bill first
     * (what the build already owes is older work than anything
     * new), then the cursor's unvisited entries in layout order.
     */
    public static List<Attempt> attemptOrder(int billCount, int cursor, int totalEntries) {
        List<Attempt> out = new ArrayList<>();
        for (int i = 0; i < Math.max(0, billCount); i++) out.add(new Attempt(true, i));
        for (int i = Math.max(0, cursor); i < Math.max(0, totalEntries); i++) out.add(new Attempt(false, i));
        return out;
    }

    /**
     * Run one step over the attempt order under the skip-window
     * bound (§70.2): a step attempts at most {@code skipWindow}
     * entries past its last placement (RESOLVED entries are not
     * attempts past anything — they cost no placement and do not
     * consume the window), so a deep stock-out can never make one
     * step scan a whole layout. A step stops early when the
     * handler reports the project is no longer steppable (the
     * handler returns null — e.g. the tunnel BLOCKED flip).
     * Every failure is a bill entry, never a halt: this method
     * has no failure return.
     */
    public static StepResult runStep(List<Attempt> order, int skipWindow, AttemptHandler handler) {
        int window = Math.max(1, skipWindow);
        int attempted = 0, placed = 0, sincePlacement = 0;
        if (order == null || handler == null) return new StepResult(0, 0);
        for (Attempt a : order) {
            if (sincePlacement >= window) break;
            Outcome o = handler.attempt(a);
            if (o == null) break; // the project left the steppable state mid-step (BLOCKED / world gone)
            attempted++;
            switch (o) {
                case PLACED -> { placed++; sincePlacement = 0; }
                case PENDED -> sincePlacement++;
                case RESOLVED -> { /* no placement spent, no window consumed */ }
            }
        }
        return new StepResult(attempted, placed);
    }

    // ------------------------------------------------------------ the construction bill (§70.2)

    /** The dedupe key of one layout entry: its cell for placed entries, the raw entry for consume entries (excavation entries never bill). */
    public static String billKey(String entry) {
        if (entry == null) return null;
        if (entry.startsWith("C:")) return entry;
        var parsed = MaintenanceMath.parseEntry(entry);
        return parsed.map(e -> e.key()).orElse(entry);
    }

    /**
     * Parse a persisted bill field (space-joined encoded entries)
     * into an ordered list. Absent/blank = empty bill. Placed
     * entries dedupe by cell key (one bill line per cell);
     * consume entries ("C:MATERIAL") do NOT dedupe — each one is
     * a distinct unit owed, however many share a material.
     */
    public static List<String> parseBill(String field) {
        List<String> out = new ArrayList<>();
        if (field == null || field.isBlank()) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (String e : field.split(" ")) {
            if (e.isBlank()) continue;
            if (e.startsWith("C:") || seen.add(billKey(e))) out.add(e);
        }
        return out;
    }

    /** The persisted form of a bill: space-joined encoded entries, exactly the §60 repair-blocks encoding. */
    public static String encodeBill(List<String> bill) {
        return bill == null ? "" : String.join(" ", bill);
    }

    /** Add an entry to a bill (key-deduped for placed entries; consume entries always add — each is a unit owed); returns true when it was added. */
    public static boolean billAdd(List<String> bill, String entry) {
        if (bill == null || entry == null) return false;
        if (!entry.startsWith("C:")) {
            String key = billKey(entry);
            for (String e : bill) if (billKey(e).equals(key)) return false;
        }
        bill.add(entry);
        return true;
    }

    /** Remove the entry with this key from a bill; returns true when one was removed. */
    public static boolean billRemoveKey(List<String> bill, String key) {
        if (bill == null || key == null) return false;
        return bill.removeIf(e -> billKey(e).equals(key));
    }

    // ------------------------------------------------------------ held entries (§70.4)

    /** Encode one held record: {@code entry>STANDING} — the plan entry, then what stands in the way. */
    public static String encodeHeld(String entry, String standing) {
        return entry + ">" + standing;
    }

    /** Parse persisted held records into key → standing material (insertion order kept). */
    public static Map<String, String> parseHeld(String field) {
        Map<String, String> out = new LinkedHashMap<>();
        if (field == null || field.isBlank()) return out;
        for (String rec : field.split(" ")) {
            if (rec.isBlank()) continue;
            int cut = rec.lastIndexOf('>');
            if (cut <= 0 || cut == rec.length() - 1) continue;
            out.put(billKey(rec.substring(0, cut)), rec.substring(cut + 1));
        }
        return out;
    }

    /** The persisted form of the held set: one {@code entry>STANDING} record per held bill entry, in bill order. */
    public static String encodeHeld(List<String> bill, Map<String, String> held) {
        if (bill == null || held == null || held.isEmpty()) return "";
        List<String> out = new ArrayList<>();
        for (String e : bill) {
            String standing = held.get(billKey(e));
            if (standing != null) out.add(encodeHeld(e, standing));
        }
        return String.join(" ", out);
    }

    /** The Town Needs held line for one held entry (§70.10): names the plan material and what stands in the way. */
    public static String heldLine(String entry, String standing) {
        String mat = entry;
        var parsed = MaintenanceMath.parseEntry(entry == null ? "" : entry);
        if (parsed.isPresent()) mat = parsed.get().material();
        else if (entry != null && entry.startsWith("C:")) mat = entry.substring(2);
        return "held: " + mat + " — a " + standing + " stands in the way";
    }

    // ------------------------------------------------------------ standing accounting + completion (§70.9)

    /** Entries standing right now: visited entries minus those still on the bill (bill ⊆ visited by construction). */
    public static int standingCount(int cursor, int billSize) {
        return Math.max(0, cursor - Math.max(0, billSize));
    }

    /** Bill entries that are NOT held — the ones still owed real work. */
    public static int pendingCount(List<String> bill, Map<String, String> held) {
        if (bill == null) return 0;
        int n = 0;
        for (String e : bill) if (held == null || !held.containsKey(billKey(e))) n++;
        return n;
    }

    /** The completion judge's verdict (§70.9). */
    public enum Completion {
        /** More work is owed (cursor unfinished, or unheld bill entries remain, or the scan found missing entries). */
        NOT_READY,
        /** Cursor swept, bill empty, verification scan found every observed entry standing. */
        COMPLETE,
        /** Cursor swept and every remaining bill entry is held: the project completes WITH holds (§70.9). */
        COMPLETE_WITH_HOLDS,
        /** The verdict cannot land yet: some visited cells were unobserved (unloaded chunks) — unknown is not standing. */
        DEFERRED_UNOBSERVED
    }

    /**
     * Judge completion (§70.9): (a) the cursor has swept the full
     * layout, (b) the bill holds no unheld entries, and (c) a
     * verification scan finds no missing entries among OBSERVED
     * cells. Unobserved cells defer the verdict — under §60
     * unknown is not damage; under §70 unknown is not standing
     * either.
     *
     * @param scanMissing    visited entries the verification scan observed missing (they join the bill)
     * @param scanUnobserved visited entries the scan could not observe this pass
     */
    public static Completion completionVerdict(boolean cursorDone, List<String> bill, Map<String, String> held,
                                               int scanMissing, int scanUnobserved) {
        if (!cursorDone) return Completion.NOT_READY;
        if (scanMissing > 0) return Completion.NOT_READY;
        if (pendingCount(bill, held) > 0) return Completion.NOT_READY;
        if (scanUnobserved > 0) return Completion.DEFERRED_UNOBSERVED;
        return (held != null && !held.isEmpty() && bill != null && !bill.isEmpty())
                ? Completion.COMPLETE_WITH_HOLDS : Completion.COMPLETE;
    }

    /**
     * The one project progress line (§70.10), rendered identically
     * by the GUI leg and the text leg from this single source:
     * "83/98 standing · 3 pending · 1 held".
     */
    public static String progressLine(int total, int cursor, List<String> bill, Map<String, String> held) {
        int billSize = bill == null ? 0 : bill.size();
        int heldN = 0;
        if (bill != null && held != null) for (String e : bill) if (held.containsKey(billKey(e))) heldN++;
        return standingCount(cursor, billSize) + "/" + Math.max(0, total) + " standing · "
                + (billSize - heldN) + " pending · " + heldN + " held";
    }

    // ------------------------------------------------------------ the shortfall-contract dedupe set (§70.6/§70.7 GAP-2)

    /** Parse a posted-flag field into its material set: comma-joined names; a legacy single value parses as a one-element set. */
    public static Set<String> parsePostedSet(String field) {
        Set<String> out = new LinkedHashSet<>();
        if (field == null || field.isBlank()) return out;
        for (String s : field.split(",")) if (!s.isBlank()) out.add(s.trim());
        return out;
    }

    /** The persisted form of a posted set: comma-joined material names (empty set = empty field, as shipped). */
    public static String encodePostedSet(Set<String> set) {
        return set == null ? "" : String.join(",", set);
    }

    /**
     * GAP-2 flag hygiene (§70.7.3): a posted flag is STALE when it
     * names the material but no live OPEN/ACCEPTED contract for
     * the project + item stands on the board — the contract was
     * filled by a hauler or expired, and the flag must not mute
     * the next stock-out. A stale flag is dropped and the stall
     * re-posts on the spot, so every stock-out runs its own clock.
     */
    public static boolean flagStale(Set<String> posted, String material, boolean liveContractExists) {
        return posted != null && material != null && posted.contains(material) && !liveContractExists;
    }

    // ------------------------------------------------------------ GAP-3: delivery-point preference (§70.7.3)

    /**
     * GAP-3 (§70.7.3): among candidate projects (same faction,
     * same template), prefer the one whose store chest equals the
     * contract's §67-stamped delivery point. Returns the index of
     * the chest-matching candidate, or -1 when no stamp resolves
     * (the caller falls back to the first template match, as
     * shipped).
     */
    public static int preferByDeliveryPoint(List<String> candidateChestRefs, String deliveryPoint) {
        if (candidateChestRefs == null || deliveryPoint == null || deliveryPoint.isBlank()) return -1;
        for (int i = 0; i < candidateChestRefs.size(); i++) {
            if (deliveryPoint.equals(candidateChestRefs.get(i))) return i;
        }
        return -1;
    }
}
