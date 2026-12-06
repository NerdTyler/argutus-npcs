package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * §50 hotfix (1.5.35) — the ONE shared resolver between template bills
 * and Director material contracts.
 *
 * THE DEFECT: BuildMaterials bills speak in variant-FAMILY keys where
 * the build plan itself is variant-split — CITIZEN_HOUSE bills "WOOL"
 * while its Templates layout places WHITE_WOOL + RED_WOOL. "WOOL" is
 * not a Material in either target API (verified against the Paper
 * 1.21.1 and 26.3 Material enums: no bare WOOL / BED / CARPET
 * constants exist; GLASS, GLASS_PANE, TERRACOTTA, OAK_PLANKS and every
 * colour-prefixed variant ARE concrete), so a contract posted for the
 * raw bill key is undeliverable. The BuildEngine never hits this: it
 * posts the exact Material of the layout entry it is placing.
 *
 * THE RULE: a bill key that is itself concrete posts as-is. A family
 * key resolves to the template's ACTUAL variant items — the variants
 * counted from that template's own Templates layout (the build plan),
 * with the bill quantity distributed across them in layout
 * proportion (largest remainder, layout first-appearance order). A
 * template whose own layout uses none of the family (MARKET_STALL's
 * canopy wool) falls back to the family's variants pooled from every
 * known template's layout — still layout data, never a per-template
 * special case. A key that resolves to nothing is UNRESOLVABLE: the
 * poster posts nothing for it and logs SEVERE naming template + key.
 */
public final class MaterialVariants {
    private MaterialVariants() {}

    /** One concrete contract line: an exact item key and its count. */
    public record Line(String item, int qty) {}

    /**
     * The outcome of planning the Director's material post for one
     * shortfall entry: the concrete lines to post (empty when
     * unresolvable) and the SEVERE lines to log (empty when resolved).
     * The live poster (NpcManager.directorSecureHousing) acts on this
     * verbatim, so tests pin the poster's behaviour through it.
     */
    public record PostPlan(List<Line> posts, List<String> severes) {
        public boolean resolved() { return severes.isEmpty() && !posts.isEmpty(); }
    }

    /** Every template BuildMaterials can bill (explicit rows + the default-bill footprint catalog). */
    public static final List<String> ALL_TEMPLATES = List.of(
            "CITIZEN_HOUSE", "BAKERY", "TACKLE_SHOP", "LUMBER_YARD", "SMITHY", "GUARD_POST",
            "WAREHOUSE", "HOSPITAL", "APARTMENT_BLOCK", "RULERS_SEAT", "TAVERN", "HOTEL",
            "MARKET_STALL", "MARKET_HALL", "TOWN_HALL", "BARN", "WORKSHOP", "WATCHTOWER",
            "LIBRARY", "MONUMENT", "KEEP", "COURTHOUSE", "TEMPLE", "GRANARY", "ARENA",
            "BARRACKS", "MANOR", "INFRASTRUCTURE_HUB",
            "HUT", "PORT", "SCHOOL", "SHRINE", "CATHEDRAL", "PRISON", "EMBASSY", "JAIL",
            "STATION", "LIGHTHOUSE",
            // §80 (1.5.39): the industry sites + the corporate office.
            "FACTORY_FARM", "MATERIALS_YARD", "MINE_WORKS", "CANNERY", "SAWMILL",
            "GAME_HALL", "CORPORATE_OFFICE");

    /** Every government style BuildMaterials knows (bill PRIMARY resolution varies by it). */
    public static final List<String> ALL_GOVERNMENTS = List.of(
            "fascist", "monarchy", "republic", "theocracy", "collective", "oligarchy",
            "anarchist", "warband", "junta", "feudal", "technocracy");

    /**
     * The resolver's own concrete-item table: every item key a poster
     * may ever emit. Grounded in the two target Material enums (see
     * class doc) and in the keys the bills / layouts / great-project
     * stage bills actually use. Family keys (WOOL, BED, CARPET, …)
     * are deliberately ABSENT — absence is what makes a key a family.
     */
    private static final Set<String> CONCRETE = Set.of(
            // style primaries + roads
            "STONE_BRICKS", "BRICKS", "SANDSTONE", "OAK_LOG", "COBBLESTONE", "STONE",
            "SMOOTH_STONE", "POLISHED_DEEPSLATE", "POLISHED_DIORITE", "DIRT_PATH",
            // bill extras
            "GLASS", "IRON_INGOT", "CHEST", "HAY_BLOCK", "BARREL", "BREWING_STAND", "BOOKSHELF",
            // layout materials
            "OAK_PLANKS", "WHITE_WOOL", "RED_WOOL", "TORCH",
            // great-project stage bills (ProjectMath)
            "GRAVEL", "OAK_FENCE", "IRON_BARS", "GOLD_INGOT", "CANDLE", "LANTERN",
            "WHEAT", "QUARTZ_BLOCK", "NETHERITE_INGOT", "BREAD",
            // §80 industry sites (1.5.39)
            "DIRT", "OAK_FENCE_GATE", "RAIL", "FURNACE", "IRON_BLOCK", "STONECUTTER", "CAMPFIRE", "LECTERN");

    /** True when the key names one concrete, deliverable item in the resolver's table. */
    public static boolean isConcrete(String key) {
        return key != null && CONCRETE.contains(key);
    }

    /** The resolver's concrete table (read-only view for audits/tests). */
    public static Set<String> concreteKeys() { return CONCRETE; }

    /** A key belongs to family F when it is a concrete variant named {@code <VARIANT>_F}. */
    private static boolean inFamily(String item, String familyKey) {
        return item != null && familyKey != null && item.endsWith("_" + familyKey) && isConcrete(item);
    }

    /** Variant → occurrence count in one template's layout, in first-appearance order. */
    public static Map<String, Integer> layoutVariantCounts(String template, String governmentId, String familyKey) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String entry : Templates.layout(template, governmentId)) {
            int cut = entry.lastIndexOf(',');
            if (cut < 0) continue;
            String mat = entry.substring(cut + 1);
            if (inFamily(mat, familyKey)) out.merge(mat, 1, Integer::sum);
        }
        return out;
    }

    /** Variant → occurrence count pooled over EVERY known template's layout (same government). */
    private static Map<String, Integer> pooledVariantCounts(String governmentId, String familyKey) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String t : ALL_TEMPLATES)
            layoutVariantCounts(t, governmentId, familyKey).forEach((k, v) -> out.merge(k, v, Integer::sum));
        return out;
    }

    /**
     * Distribute {@code total} across weighted variants: floor shares
     * by weight, the remainder one each to the largest fractional
     * parts (ties keep layout order). Zero-quantity lines are dropped;
     * the surviving lines always sum to {@code total} (total &gt; 0).
     */
    private static List<Line> distribute(Map<String, Integer> weights, int total) {
        if (weights.isEmpty() || total <= 0) return List.of();
        int wSum = weights.values().stream().mapToInt(Integer::intValue).sum();
        if (wSum <= 0) return List.of();
        List<String> keys = new ArrayList<>(weights.keySet());
        int[] qty = new int[keys.size()];
        double[] frac = new double[keys.size()];
        int assigned = 0;
        for (int i = 0; i < keys.size(); i++) {
            double exact = (double) total * weights.get(keys.get(i)) / wSum;
            qty[i] = (int) Math.floor(exact);
            frac[i] = exact - qty[i];
            assigned += qty[i];
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) order.add(i);
        order.sort((a, b) -> {
            int c = Double.compare(frac[b], frac[a]);
            return c != 0 ? c : Integer.compare(a, b);
        });
        for (int r = total - assigned, k = 0; r > 0; r--, k++) qty[order.get(k % order.size())]++;
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) if (qty[i] > 0) out.add(new Line(keys.get(i), qty[i]));
        return List.copyOf(out);
    }

    /**
     * Resolve ONE bill/shortfall entry for posting. Concrete keys and
     * PRIMARY (the style primary — layout data via the government
     * style) post as a single line; a family key splits across the
     * template's layout variants (pooled-layout fallback when the
     * template's own plan uses none); anything else is unresolvable
     * and yields a SEVERE naming the template + key, with no posts.
     */
    public static PostPlan planEntry(String template, String governmentId, String billKey, int qty) {
        if (billKey == null || qty <= 0) return new PostPlan(List.of(), List.of());
        if ("PRIMARY".equals(billKey)) {
            String primary = BuildMaterials.styleFor(governmentId).primaryMaterial();
            return new PostPlan(List.of(new Line(primary, qty)), List.of());
        }
        if (isConcrete(billKey)) return new PostPlan(List.of(new Line(billKey, qty)), List.of());
        Map<String, Integer> weights = layoutVariantCounts(template, governmentId, billKey);
        if (weights.isEmpty()) weights = pooledVariantCounts(governmentId, billKey);
        List<Line> lines = distribute(weights, qty);
        if (!lines.isEmpty()) return new PostPlan(lines, List.of());
        return new PostPlan(List.of(), List.of("ArgutusNpcs Director materials: cannot resolve bill key '"
                + billKey + "' for template " + template + " to concrete items — posting NOTHING for this entry"
                + " (the key is not a concrete item and no layout variant of its family exists)."));
    }

    /**
     * The live poster's plan: the FIRST shortfall entry of a project,
     * resolved — exactly the entry directorSecureHousing posts per
     * pass. An empty shortfall plans nothing and severs nothing.
     */
    public static PostPlan planFirstPost(String template, String governmentId, Map<String, Integer> shortfall) {
        if (shortfall == null || shortfall.isEmpty()) return new PostPlan(List.of(), List.of());
        var first = shortfall.entrySet().iterator().next();
        return planEntry(template, governmentId, first.getKey(), first.getValue());
    }

    /**
     * Split a total contract reward across resolved lines in
     * proportion to their quantities (largest remainder on whole
     * units); the shares sum to {@code totalReward} exactly.
     */
    public static List<Double> splitReward(double totalReward, List<Line> lines) {
        if (lines.isEmpty()) return List.of();
        int qSum = lines.stream().mapToInt(Line::qty).sum();
        if (qSum <= 0) return lines.stream().map(l -> 0.0).toList();
        double[] share = new double[lines.size()];
        double[] frac = new double[lines.size()];
        long whole = (long) Math.floor(totalReward);
        long assigned = 0;
        for (int i = 0; i < lines.size(); i++) {
            double exact = totalReward * lines.get(i).qty() / qSum;
            share[i] = Math.floor(exact);
            frac[i] = exact - share[i];
            assigned += (long) share[i];
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) order.add(i);
        order.sort((a, b) -> {
            int c = Double.compare(frac[b], frac[a]);
            return c != 0 ? c : Integer.compare(a, b);
        });
        for (long r = whole - assigned, k = 0; r > 0; r--, k++) share[order.get((int) (k % order.size()))]++;
        share[lines.size() - 1] += totalReward - java.util.Arrays.stream(share).sum(); // absorb any fractional tail on the last line
        List<Double> out = new ArrayList<>();
        for (double s : share) out.add(s);
        return List.copyOf(out);
    }
}
