package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Town Needs rollup (SPEC §45, NPCs 1.5.10) — the pure math of the
 * per-town needs panel. The panel REPORTS: it reads the same live
 * stores the Director already uses (the town's material/food chests,
 * the planner queue, the faction treasury, the Director's claim
 * queue and contract pricing) and computes shortfalls. It writes
 * nothing, buys nothing, conjures nothing.
 *
 * Bukkit-free: chest contents arrive as item-name totals, project
 * block lists as raw entry strings, money as doubles.
 */
public final class NeedsMath {
    private NeedsMath() {}

    // ------------------------------------------------------------ materials

    /** One material line of a project's need: what the chest holds vs what the build still requires. */
    public record ItemNeed(String item, int have, int need) {
        public int missing() { return Math.max(0, need - have); }
        public boolean met() { return missing() == 0; }
    }

    /** Per-item needs of one requirement set against one stock: every required item (need &gt; 0), sorted by item name for a stable display. */
    public static List<ItemNeed> itemNeeds(Map<String, Integer> required, Map<String, Integer> stock) {
        if (required == null || required.isEmpty()) return List.of();
        List<String> items = new ArrayList<>(required.keySet());
        Collections.sort(items);
        List<ItemNeed> out = new ArrayList<>();
        for (String item : items) {
            int need = required.getOrDefault(item, 0);
            if (need <= 0) continue;
            int have = stock == null ? 0 : stock.getOrDefault(item, 0);
            out.add(new ItemNeed(item, have, need));
        }
        return List.copyOf(out);
    }

    /** Total missing units across a set of item needs. */
    public static int totalMissing(List<ItemNeed> needs) {
        int n = 0;
        if (needs != null) for (ItemNeed in : needs) n += in.missing();
        return n;
    }

    /**
     * The materials a build project's UNPLACED block entries will
     * still draw from its material chest — counted exactly the way
     * BuildEngine.placeOne consumes them: a placed-block entry
     * "x,y,z,MATERIAL" draws 1 of MATERIAL, a shipbuild consume
     * entry "C:MATERIAL" draws 1 of MATERIAL, an excavation entry
     * "R:x,y,z" draws nothing. Entries the engine cannot parse draw
     * nothing. (An entry the engine later finds obstructed is
     * skipped without consuming — this count is the engine's own
     * upper-bound view, which is what a needs report should show.)
     */
    public static Map<String, Integer> remainingBill(String[] entries, int placed) {
        return remainingBill(entries, placed, null);
    }

    /**
     * §70 (1.5.34): the bill-aware remainder — a project's needs
     * are its cursor-remaining entries PLUS its construction bill
     * (the §70 pending-blocks: entries visited but not standing),
     * deduped by entry: a pended entry sits behind the cursor, so
     * it is counted once, from the bill, never twice. Held
     * entries are part of the bill and count here too — the town
     * still owes their materials the day the obstruction moves.
     */
    public static Map<String, Integer> remainingBill(String[] entries, int placed, List<String> pendingEntries) {
        Map<String, Integer> out = new LinkedHashMap<>();
        java.util.Set<String> pendingSet = pendingEntries == null ? java.util.Set.of() : new java.util.HashSet<>(pendingEntries);
        if (entries != null) {
            for (int i = Math.max(0, placed); i < entries.length; i++) {
                if (entries[i] != null && pendingSet.contains(entries[i])) continue; // counted from the bill below, never twice
                String mat = entryMaterial(entries[i]);
                if (mat != null) out.merge(mat, 1, Integer::sum);
            }
        }
        if (pendingEntries != null) {
            for (String e : pendingEntries) {
                String mat = entryMaterial(e);
                if (mat != null) out.merge(mat, 1, Integer::sum);
            }
        }
        return out;
    }

    /** The material one block entry draws, or null when it draws nothing. */
    static String entryMaterial(String entry) {
        if (entry == null || entry.isBlank()) return null;
        if (entry.startsWith("C:")) {
            String m = entry.substring(2);
            return m.isBlank() ? null : m;
        }
        if (entry.startsWith("R:")) return null; // excavation clears, never consumes
        String[] parts = entry.split(",");
        return parts.length == 4 && !parts[3].isBlank() ? parts[3] : null;
    }

    // ------------------------------------------------------------ food

    /**
     * Days of food reserve: the Director's own accounting
     * (FoodMath.daysOfFood — the same numbers foodDaysOf and the
     * reserve target act on). No mouths = no drain =
     * Integer.MAX_VALUE; an empty chest with mouths to feed = 0.
     */
    public static int reserveDays(int stockUnits, double dailyConsumption) {
        return FoodMath.daysOfFood(stockUnits, dailyConsumption);
    }

    // ------------------------------------------------------------ money

    /** One priced obligation against the faction treasury. */
    public record Obligation(String label, double amount) {}

    /** Sum of every obligation (the rollup the headroom is measured against). */
    public static double totalObligations(List<Obligation> obligations) {
        double total = 0;
        if (obligations != null) for (Obligation o : obligations) total += o.amount();
        return total;
    }

    /** Balance minus every obligation: positive = headroom, negative = shortfall. */
    public static double headroom(double balance, List<Obligation> obligations) {
        return balance - totalObligations(obligations);
    }

    /**
     * The Director's material-contract price for a project's
     * shortfall — the exact formula directorSecureHousing posts
     * with: total shortfall units × the per-unit rate, capped at
     * the material-contract cap.
     */
    public static double priceShortfall(Map<String, Integer> shortfall, double perUnit, double cap) {
        if (shortfall == null || shortfall.isEmpty()) return 0;
        int units = 0;
        for (int q : shortfall.values()) units += Math.max(0, q);
        return Math.min(cap, units * perUnit);
    }

    /** Queued claim buys priced the way approval prices them: one claim cost per queued claim (approveQueuedClaim). */
    public static double claimQueueCost(int queuedClaims, double claimCost) {
        return Math.max(0, queuedClaims) * Math.max(0, claimCost);
    }

    // ------------------------------------------------------------ the report shape

    /** One project's needs: its raw template, its state (ACTIVE underway / QUEUED in the town plan), and its per-item lines. */
    public record ProjectNeed(String template, String state, List<ItemNeed> items, List<String> heldLines) {
        /** Pre-§70 shape: no held entries. */
        public ProjectNeed(String template, String state, List<ItemNeed> items) {
            this(template, state, items, List.of());
        }
        public int missingUnits() { return totalMissing(items); }
        public boolean fullyStocked() { return missingUnits() == 0; }
        /** The shortfall as a bill (item → missing) — the shape the Director prices contracts from. */
        public Map<String, Integer> shortfall() {
            Map<String, Integer> out = new LinkedHashMap<>();
            for (ItemNeed in : items) if (in.missing() > 0) out.put(in.item(), in.missing());
            return out;
        }
    }

    /** One outstanding Director buy contract line (food section): what is still owed on it and what it pays. */
    public record ContractLine(String item, int amount, int delivered, double reward) {
        public int remaining() { return Math.max(0, amount - delivered); }
    }

    /** The food section: edible units on hand, the town's daily drain, the reserve that leaves, and the Director's open food contracts. */
    public record FoodNeed(int stockUnits, double dailyConsumption, int daysOfReserve, List<ContractLine> contracts) {}

    /** The money section: the faction treasury (towns share the faction purse) against everything the Director has queued against it plus this town's own bills. */
    public record MoneyNeed(boolean treasuryKnown, double balance, List<Obligation> obligations) {
        public double totalObligations() { return NeedsMath.totalObligations(obligations); }
        public double headroom() { return NeedsMath.headroom(balance, obligations); }
    }

    /**
     * The care section (§66, 1.5.24): the town's healing capacity and its
     * tavern, as facts. Hospital beds standing and free, whether a healer
     * staffs them, whether the temple door stands open, how many citizens
     * are abed injured right now, and the tavern's presence/state/operator.
     * Reported, never gated: under the settled recovery law a town with no
     * hospital is viable — slower and more fragile, not broken.
     */
    public record CareNeed(int hospitalBeds, int hospitalBedsFree, boolean healerStaffed,
                           boolean templePath, int injuredCitizens,
                           boolean tavernPresent, boolean tavernOpen, String tavernOperator) {
        public boolean anyCare() { return hospitalBeds > 0 || templePath; }
    }

    /**
     * The lodging section (§69, 1.5.34): the town's tourist lodging as
     * facts — a hotel standing (and its rooms + operator), how many
     * B&Bs stand open and who keeps them, tonight's occupancy
     * (lodged / capacity), and lifetime guest-nights. Reported, never
     * gated, exactly like Care: a lodging-less town is a town whose
     * visitors sleep informal, not an unmet need — the Report's
     * allMet verdict ignores it.
     */
    public record LodgingNeed(boolean hotelStanding, int hotelRooms, String hotelOperator,
                              int bnbCount, int bnbOpen, List<String> bnbKeepers,
                              int capacity, int lodgedTonight, int guestNights) {
        public static LodgingNeed none() { return new LodgingNeed(false, 0, "", 0, 0, List.of(), 0, 0, 0); }
        public boolean anyLodging() { return hotelStanding || bnbCount > 0; }
    }

    /** The whole rollup for one town. */
    public record Report(String townName, String factionName,
                         List<ProjectNeed> activeProjects, List<ProjectNeed> queuedProjects,
                         FoodNeed food, MoneyNeed money, CareNeed care, LodgingNeed lodging) {
        /** Pre-§69 shape: no lodging section (reads as no lodging). */
        public Report(String townName, String factionName,
                      List<ProjectNeed> activeProjects, List<ProjectNeed> queuedProjects,
                      FoodNeed food, MoneyNeed money, CareNeed care) {
            this(townName, factionName, activeProjects, queuedProjects, food, money, care, LodgingNeed.none());
        }
        public List<ProjectNeed> allProjects() {
            List<ProjectNeed> out = new ArrayList<>(activeProjects);
            out.addAll(queuedProjects);
            return out;
        }
        public int totalMissingUnits() {
            int n = 0;
            for (ProjectNeed p : allProjects()) n += p.missingUnits();
            return n;
        }
        /**
         * The panel's plain verdict: every listed project fully
         * stocked, at least a full day's food in reserve (or no
         * mouths to feed), and a treasury that covers every
         * obligation (when the treasury could be read at all).
         */
        public boolean allMet() {
            for (ProjectNeed p : allProjects()) if (!p.fullyStocked()) return false;
            if (food.dailyConsumption() > 0 && food.daysOfReserve() < 1) return false;
            return !money.treasuryKnown() || money.headroom() >= 0;
        }
    }
}
