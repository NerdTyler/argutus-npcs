package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Town planner (SPEC §19): a PURE queue builder. Given the population
 * tier, government, doctrine, industries present and storage totals, it
 * returns the ordered build queue — houses first (beds = housing
 * capacity), then industry shops, civic buildings, the government
 * signature building, and the town hall at City tier.
 *
 * Hard rules baked in: Anarchist factions get NO queue (no planner —
 * citizens self-build, §19.2); a NONE tier builds nothing; projects are
 * built one at a time, inside owned claims, on leadership-marked plots,
 * from real storage materials (shortfall reported per project).
 * Doctrine overlays add/remove projects; Ascetic removes the market row.
 */
public final class TownPlanner {
    private TownPlanner() {}

    public record Project(String template, Map<String, Integer> bill,
                          Map<String, Integer> shortfall, int totalBlocks) {}

    private static final Map<String, String> SHOP_FOR_INDUSTRY = Map.of(
            "farmer", "BAKERY", "miner", "SMITHY", "fisher", "TACKLE_SHOP",
            "woodcutter", "LUMBER_YARD", "digger", "WAREHOUSE", "hunter", "GUARD_POST");

    public static List<Project> buildQueue(PopulationTiers.Tier tier, String governmentId, String doctrineId,
                                           Set<String> industries, Map<String, Integer> storageTotals) {
        if (tier == null || tier == PopulationTiers.Tier.NONE) return List.of();
        if (governmentId != null && governmentId.equalsIgnoreCase("anarchist")) return List.of();
        String doctrine = doctrineId == null ? "" : doctrineId.toLowerCase();

        List<String> templates = new ArrayList<>();
        int houses = switch (tier) {
            case HAMLET -> 2; case TOWN -> 4; case CITY -> 8; case NONE -> 0;
        };
        for (int i = 0; i < houses; i++) templates.add("CITIZEN_HOUSE");

        if (industries != null) {
            for (String industry : List.of("farmer", "miner", "fisher", "woodcutter", "digger", "hunter")) {
                if (industries.contains(industry)) templates.add(SHOP_FOR_INDUSTRY.get(industry));
            }
        }
        // Doctrine overlays ride with the shops they extend.
        switch (doctrine) {
            case "agrarian" -> templates.add("BARN");
            case "industrial" -> templates.add("WORKSHOP");
            case "scholarly" -> templates.add("LIBRARY");
            case "militarist" -> templates.add("WATCHTOWER");
            default -> { }
        }
        boolean ascetic = doctrine.equals("ascetic");
        if (tier != PopulationTiers.Tier.HAMLET && !ascetic) templates.add("MARKET_STALL");
        if (tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY) templates.add("WAREHOUSE");
        if (doctrine.equals("mercantile")) templates.add("MARKET_HALL");

        String signature = BuildMaterials.styleFor(governmentId).signatureTemplate();
        if (signature != null && tier != PopulationTiers.Tier.HAMLET) templates.add(signature);
        if (tier == PopulationTiers.Tier.CITY) templates.add("TOWN_HALL");

        List<Project> queue = new ArrayList<>();
        for (String t : templates) {
            Map<String, Integer> bill = BuildMaterials.bill(t, governmentId);
            queue.add(new Project(t, bill, BuildMaterials.shortfall(bill, storageTotals),
                    BuildMaterials.totalBlocks(bill)));
        }
        return List.copyOf(queue);
    }
}
