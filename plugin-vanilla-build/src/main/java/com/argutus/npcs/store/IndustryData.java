package com.argutus.npcs.store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * §56/§57 (1.5.18) — the industry &amp; union books, kept as map
 * lists in TownStore (the town data family) and manipulated
 * through these static helpers so the accounting is unit-testable
 * without a server. Absent-safe throughout, like every store in
 * this tree. Town keys follow the §52 convention: a capital's
 * townId is "" and its factionId separates it from other capitals.
 *
 * Stock map:   {townId, factionId, industry, item, qty,
 *               produced, fed, sold} — the cumulative counters
 *               carry the §56.1 invariant:
 *               qty + fed + sold == produced, at all times.
 * Revenue map: {townId, factionId, industry, day, contract,
 *               divinity, wages, arrears, settled} — one entry
 *               per town+industry per day; arrears is the unpaid
 *               dividend pool carried INTO the entry's settlement.
 * Local map:   {townId, factionId, industry, members[], fund,
 *               formedDay, state ACTIVE|STRIKING|SETTLED,
 *               arrearsDays, arrearsAmount, contentDays,
 *               lastSuppressedDay} — one union local per
 *               town+industry (§57).
 * Market map:  {item, day, startPrice, startQty, elasticity,
 *               soldTotal, soldByFaction{}, soldByTown{}} — the
 *               SERVER-WIDE day state for one item (§56.3): all
 *               factions share one market, so the sold counters
 *               are global.
 */
public final class IndustryData {
    private IndustryData() {}

    private static String str(Map<String, Object> m, String key) {
        return String.valueOf(m.getOrDefault(key, ""));
    }

    private static double num(Map<String, Object> m, String key) {
        return m.get(key) instanceof Number n ? n.doubleValue() : 0;
    }

    private static int inum(Map<String, Object> m, String key) {
        return m.get(key) instanceof Number n ? n.intValue() : 0;
    }

    private static long lnum(Map<String, Object> m, String key) {
        return m.get(key) instanceof Number n ? n.longValue() : 0;
    }

    // ------------------------------------------------------------ stock (§56.1)

    public static Map<String, Object> stockEntry(List<Map<String, Object>> stock, String townId, String factionId,
                                                 String industry, boolean create) {
        for (Map<String, Object> e : stock) {
            if (!str(e, "townId").equals(townId) || !str(e, "factionId").equals(factionId)
                    || !str(e, "industry").equals(industry)) continue;
            return e;
        }
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("townId", townId);
        e.put("factionId", factionId);
        e.put("industry", industry);
        e.put("item", "");
        e.put("qty", 0);
        e.put("produced", 0);
        e.put("fed", 0);
        e.put("sold", 0);
        stock.add(e);
        return e;
    }

    public static List<Map<String, Object>> stockOfTown(List<Map<String, Object>> stock, String townId, String factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : stock)
            if (str(e, "townId").equals(townId) && str(e, "factionId").equals(factionId)) out.add(e);
        return out;
    }

    public static String stockItem(Map<String, Object> e) { return str(e, "item"); }

    public static void setStockItem(Map<String, Object> e, String item) { e.put("item", item); }

    public static int stockQty(Map<String, Object> e) { return inum(e, "qty"); }

    /** Production lands: on-hand and the cumulative produced counter rise together. */
    public static void produce(Map<String, Object> e, int units) {
        if (units <= 0) return;
        e.put("qty", stockQty(e) + units);
        e.put("produced", inum(e, "produced") + units);
    }

    /** Stock fed into the town's chests: on-hand falls, the fed counter rises — the units now live in the existing chest flows. */
    public static void feed(Map<String, Object> e, int units) {
        int take = Math.max(0, Math.min(units, stockQty(e)));
        if (take <= 0) return;
        e.put("qty", stockQty(e) - take);
        e.put("fed", inum(e, "fed") + take);
    }

    /** Stock sold by the §56 sales beat: on-hand falls, the sold counter rises. */
    public static void sell(Map<String, Object> e, int units) {
        int take = Math.max(0, Math.min(units, stockQty(e)));
        if (take <= 0) return;
        e.put("qty", stockQty(e) - take);
        e.put("sold", inum(e, "sold") + take);
    }

    /** The §56.1 invariant: every produced unit is on hand, fed to the town, or sold — never created or lost in the ledger. */
    public static boolean stockConserves(Map<String, Object> e) {
        return stockQty(e) + inum(e, "fed") + inum(e, "sold") == inum(e, "produced");
    }

    // ------------------------------------------------------------ revenue (§56.4)

    public static Map<String, Object> revenueEntry(List<Map<String, Object>> revenue, String townId, String factionId,
                                                   String industry, long day, boolean create) {
        for (Map<String, Object> e : revenue) {
            if (!str(e, "townId").equals(townId) || !str(e, "factionId").equals(factionId)
                    || !str(e, "industry").equals(industry) || lnum(e, "day") != day) continue;
            return e;
        }
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("townId", townId);
        e.put("factionId", factionId);
        e.put("industry", industry);
        e.put("day", day);
        e.put("contract", 0.0);
        e.put("divinity", 0.0);
        e.put("wages", 0.0);
        e.put("arrears", 0.0);
        e.put("settled", false);
        revenue.add(e);
        return e;
    }

    public static void revenueAdd(Map<String, Object> e, String field, double amount) {
        if (amount == 0) return;
        e.put(field, num(e, field) + amount);
    }

    public static double revenueField(Map<String, Object> e, String field) { return num(e, field); }

    public static double revenueArrears(Map<String, Object> e) { return num(e, "arrears"); }

    public static void setRevenueArrears(Map<String, Object> e, double arrears) { e.put("arrears", Math.max(0, arrears)); }

    public static boolean revenueSettled(Map<String, Object> e) { return Boolean.TRUE.equals(e.get("settled")); }

    public static void setRevenueSettled(Map<String, Object> e) { e.put("settled", true); }

    /** Profitable days for one town industry inside [fromDay, toDay]: settled-or-not entries whose income beat wages. */
    public static int profitableDays(List<Map<String, Object>> revenue, String townId, String factionId,
                                     String industry, long fromDay, long toDay) {
        int n = 0;
        for (Map<String, Object> e : revenue) {
            if (!str(e, "townId").equals(townId) || !str(e, "factionId").equals(factionId)
                    || !str(e, "industry").equals(industry)) continue;
            long d = lnum(e, "day");
            if (d < fromDay || d > toDay) continue;
            if (num(e, "contract") + num(e, "divinity") - num(e, "wages") > 0) n++;
        }
        return n;
    }

    // ------------------------------------------------------------ union locals (§57)

    public static Map<String, Object> local(List<Map<String, Object>> locals, String townId, String factionId,
                                            String industry, boolean create) {
        for (Map<String, Object> e : locals) {
            if (!str(e, "townId").equals(townId) || !str(e, "factionId").equals(factionId)
                    || !str(e, "industry").equals(industry)) continue;
            return e;
        }
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("townId", townId);
        e.put("factionId", factionId);
        e.put("industry", industry);
        e.put("members", new ArrayList<String>());
        e.put("fund", 0.0);
        e.put("formedDay", 0L);
        e.put("state", "ACTIVE");
        e.put("arrearsDays", 0);
        e.put("arrearsAmount", 0.0);
        e.put("contentDays", 0);
        e.put("lastSuppressedDay", -1L);
        locals.add(e);
        return e;
    }

    public static List<Map<String, Object>> localsOfFaction(List<Map<String, Object>> locals, String factionId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : locals) if (str(e, "factionId").equals(factionId)) out.add(e);
        return out;
    }

    @SuppressWarnings("unchecked")
    public static List<String> members(Map<String, Object> local) {
        if (local.get("members") instanceof List<?> l) {
            List<String> out = new ArrayList<>();
            for (Object o : l) out.add(String.valueOf(o));
            return out;
        }
        return new ArrayList<>();
    }

    public static void setMembers(Map<String, Object> local, List<String> memberIds) {
        local.put("members", new ArrayList<>(memberIds));
    }

    public static double fund(Map<String, Object> local) { return num(local, "fund"); }

    public static void addFund(Map<String, Object> local, double amount) {
        local.put("fund", Math.max(0, fund(local) + amount));
    }

    public static String localState(Map<String, Object> local) { return str(local, "state"); }

    public static void setLocalState(Map<String, Object> local, String state) { local.put("state", state); }

    public static int arrearsDays(Map<String, Object> local) { return inum(local, "arrearsDays"); }

    public static void setArrearsDays(Map<String, Object> local, int days) { local.put("arrearsDays", Math.max(0, days)); }

    public static double arrearsAmount(Map<String, Object> local) { return num(local, "arrearsAmount"); }

    public static void addArrears(Map<String, Object> local, double amount) {
        if (amount > 0) local.put("arrearsAmount", arrearsAmount(local) + amount);
    }

    public static void clearArrears(Map<String, Object> local) {
        local.put("arrearsAmount", 0.0);
        local.put("arrearsDays", 0);
    }

    public static int contentDays(Map<String, Object> local) { return inum(local, "contentDays"); }

    public static void setContentDays(Map<String, Object> local, int days) { local.put("contentDays", Math.max(0, days)); }

    public static long lastSuppressedDay(Map<String, Object> local) {
        return local.get("lastSuppressedDay") instanceof Number n ? n.longValue() : -1;
    }

    // ------------------------------------------------------------ market day state (§56.3)

    public static Map<String, Object> marketState(List<Map<String, Object>> market, String item, boolean create) {
        for (Map<String, Object> e : market) if (str(e, "item").equals(item)) return e;
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("item", item);
        e.put("day", -1L);
        e.put("startPrice", 0.0);
        e.put("startQty", 0);
        e.put("elasticity", 0.0);
        e.put("soldTotal", 0);
        e.put("soldByFaction", new LinkedHashMap<String, Object>());
        e.put("soldByTown", new LinkedHashMap<String, Object>());
        market.add(e);
        return e;
    }

    /** Anchor a new day: day-start price/quantity/elasticity captured, every sold counter back to zero. */
    public static void anchorMarketDay(Map<String, Object> e, long day, double startPrice, int startQty, double elasticity) {
        e.put("day", day);
        e.put("startPrice", Math.max(0, startPrice));
        e.put("startQty", Math.max(0, startQty));
        e.put("elasticity", Math.max(0, elasticity));
        e.put("soldTotal", 0);
        e.put("soldByFaction", new LinkedHashMap<String, Object>());
        e.put("soldByTown", new LinkedHashMap<String, Object>());
    }

    public static long marketDay(Map<String, Object> e) { return lnum(e, "day"); }

    public static double marketStartPrice(Map<String, Object> e) { return num(e, "startPrice"); }

    public static int marketStartQty(Map<String, Object> e) { return inum(e, "startQty"); }

    public static double marketElasticity(Map<String, Object> e) { return num(e, "elasticity"); }

    public static int marketSoldTotal(Map<String, Object> e) { return inum(e, "soldTotal"); }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> soldMap(Map<String, Object> e, String field) {
        if (e.get(field) instanceof Map<?, ?> m) return (Map<String, Object>) m;
        Map<String, Object> out = new LinkedHashMap<>();
        e.put(field, out);
        return out;
    }

    public static int marketSoldByFaction(Map<String, Object> e, String factionId) {
        Object v = soldMap(e, "soldByFaction").get(factionId);
        return v instanceof Number n ? n.intValue() : 0;
    }

    /** The per-town scope key: faction + town — two factions' capitals both carry townId "" and must never share a bucket. */
    public static String townScopeKey(String factionId, String townKey) {
        return factionId + "|" + townKey;
    }

    public static int marketSoldByTown(Map<String, Object> e, String factionId, String townKey) {
        Object v = soldMap(e, "soldByTown").get(townScopeKey(factionId, townKey));
        return v instanceof Number n ? n.intValue() : 0;
    }

    /** Register a completed sale against every counter: global, the seller's faction, and the seller's town. */
    public static void marketRegisterSale(Map<String, Object> e, String factionId, String townKey, int qty) {
        if (qty <= 0) return;
        e.put("soldTotal", marketSoldTotal(e) + qty);
        Map<String, Object> byFaction = soldMap(e, "soldByFaction");
        byFaction.put(factionId, marketSoldByFaction(e, factionId) + qty);
        Map<String, Object> byTown = soldMap(e, "soldByTown");
        String key = townScopeKey(factionId, townKey);
        byTown.put(key, marketSoldByTown(e, factionId, townKey) + qty);
    }

    // ------------------------------------------------------------ town asset pools (§58 compensation)

    /**
     * The §52 asset pool as a persisted per-town account — the
     * compensation destination of §58 requisitions (Tyler: "the
     * cities get compensated"). Pool map: {townId, factionId,
     * balance}. The §56 daily beat drains it through the §52 pool
     * protocol (the town's project positions are paid their
     * shares, the remainder lands in the faction treasury), so a
     * compensated pool behaves exactly like a §52 rent pool, one
     * day later.
     */
    public static Map<String, Object> poolEntry(List<Map<String, Object>> pools, String townId, String factionId,
                                                boolean create) {
        for (Map<String, Object> e : pools) {
            if (!str(e, "townId").equals(townId) || !str(e, "factionId").equals(factionId)) continue;
            return e;
        }
        if (!create) return null;
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("townId", townId);
        e.put("factionId", factionId);
        e.put("balance", 0.0);
        pools.add(e);
        return e;
    }

    public static double poolBalance(Map<String, Object> e) { return num(e, "balance"); }

    public static void poolCredit(Map<String, Object> e, double amount) {
        if (amount > 0) e.put("balance", poolBalance(e) + amount);
    }

    /** Take up to amount out of the pool; returns what was actually taken. */
    public static double poolDraw(Map<String, Object> e, double amount) {
        double take = Math.max(0, Math.min(amount, poolBalance(e)));
        if (take > 0) e.put("balance", poolBalance(e) - take);
        return take;
    }

    // ------------------------------------------------------------ town events (§49 annex / dissolution)

    /** Annexation remap: the industry books keyed to the absorbed town follow it, exactly like the §52 books. */
    public static void remapTown(List<Map<String, Object>> stock, List<Map<String, Object>> revenue,
                                 List<Map<String, Object>> locals, List<Map<String, Object>> pools,
                                 String oldTownId, String newTownId, String newFactionId) {
        if (oldTownId == null || newTownId == null || oldTownId.equals(newTownId)) return;
        for (List<Map<String, Object>> book : List.of(stock, revenue, locals, pools)) {
            for (Map<String, Object> e : book) {
                if (!oldTownId.equals(str(e, "townId"))) continue;
                e.put("townId", newTownId);
                if (newFactionId != null && !newFactionId.isBlank()) e.put("factionId", newFactionId);
            }
        }
    }

    /** Dissolution: a dead town's industry books close with it (its §52 positions settle through the property sweep). */
    public static void removeTown(List<Map<String, Object>> stock, List<Map<String, Object>> revenue,
                                  List<Map<String, Object>> locals, List<Map<String, Object>> pools,
                                  String townId, String factionId) {
        for (List<Map<String, Object>> book : List.of(stock, revenue, locals, pools)) {
            book.removeIf(e -> str(e, "townId").equals(townId) && str(e, "factionId").equals(factionId));
        }
    }
}
