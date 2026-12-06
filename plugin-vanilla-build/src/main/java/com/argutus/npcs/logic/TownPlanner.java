package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.HashMap;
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
 * citizens self-build, §19.2); a NONE tier builds nothing BEYOND the
 * §62 founding bootstrap (citizen houses only, and only while beds
 * trail citizens — the ladder's first rung cannot require the ladder);
 * projects are built one at a time, inside owned claims, on
 * leadership-marked plots, from real storage materials (shortfall
 * reported per project).
 * Doctrine overlays add/remove projects; Ascetic removes the market row.
 */
public final class TownPlanner {
    private TownPlanner() {}

    public record Project(String template, Map<String, Integer> bill,
                          Map<String, Integer> shortfall, int totalBlocks) {}

    private static final Map<String, String> SHOP_FOR_INDUSTRY = Map.of(
            "farmer", "BAKERY", "miner", "SMITHY", "fisher", "TACKLE_SHOP",
            "woodcutter", "LUMBER_YARD", "digger", "WAREHOUSE", "hunter", "GUARD_POST");

    /**
     * §80 (1.5.39): the industry SITE per industry - the productive
     * structure a company raises on its HQ territory (the shop above is
     * the town's storefront for the trade; the site is the works).
     * Industries absent here (banking, security, bakery...) have no
     * site and are never output-gated for lacking one.
     */
    private static final Map<String, String> SITE_FOR_INDUSTRY = Map.of(
            "farmer", "FACTORY_FARM", "miner", "MINE_WORKS", "fisher", "CANNERY",
            "woodcutter", "SAWMILL", "digger", "MATERIALS_YARD", "hunter", "GAME_HALL");

    /** §80: the site template for an industry, or null when the industry has none. */
    public static String siteTemplateFor(String industry) {
        return industry == null ? null : SITE_FOR_INDUSTRY.get(industry.toLowerCase());
    }

    public static List<Project> buildQueue(PopulationTiers.Tier tier, String governmentId, String doctrineId,
                                           Set<String> industries, Map<String, Integer> storageTotals) {
        return buildQueue(tier, governmentId, doctrineId, industries, storageTotals, 0, 0);
    }

    /**
     * §62 (1.5.20) FOUNDING BOOTSTRAP: the population-aware queue.
     * At tier NONE the classic queue is empty and both auto-starts
     * used to return early — but NONE is exactly where a founding
     * town starts (tier counts housed+fed+paid citizens; housed
     * needs a completed house; the house needs the queue). Tyler's
     * order (2026-11-29 14:17/14:19 EST): the Director "should go
     * from nothing to a city without any player involvement."
     * So at NONE — and only at NONE — the queue carries CITIZEN_HOUSE
     * projects until housing covers the citizen count: houses,
     * nothing else (no shops, no doctrine overlays, no signature).
     * The counts threaded in are the citizen count and the HOUSED
     * count (citizens holding a bed assignment): each house covers
     * 2 more citizens, and the queue is sized on the unhoused
     * deficit. Completed houses are NOT netted here — the callers'
     * completed-template subtraction (checkAutoStart, §61's
     * plannedReserve) already removes finished houses from this
     * queue, and bedCapacityOf's +2-per-completed-house would
     * subtract every finished house a second time and stall the
     * second bootstrap house. Callers that know them thread the
     * counts (faction: citizensOf + its bedded count; town:
     * citizensOfTown + its bedded count). The 5-arg form delegates
     * with 0/0, which yields the pre-§62 empty NONE queue — every
     * HAMLET+ queue is byte-identical with or without the counts.
     */
    public static List<Project> buildQueue(PopulationTiers.Tier tier, String governmentId, String doctrineId,
                                           Set<String> industries, Map<String, Integer> storageTotals,
                                           int citizens, int housedCitizens) {
        if (tier == null) return List.of();
        if (governmentId != null && governmentId.equalsIgnoreCase("anarchist")) return List.of();
        if (tier == PopulationTiers.Tier.NONE) {
            int houses = bootstrapHouses(citizens, housedCitizens);
            if (houses <= 0) return List.of();
            List<Project> queue = new ArrayList<>();
            for (int i = 0; i < houses; i++) {
                Map<String, Integer> bill = BuildMaterials.bill("CITIZEN_HOUSE", governmentId);
                queue.add(new Project("CITIZEN_HOUSE", bill, BuildMaterials.shortfall(bill, storageTotals),
                        BuildMaterials.totalBlocks(bill)));
            }
            return List.copyOf(queue);
        }
        String doctrine = doctrineId == null ? "" : doctrineId.toLowerCase();

        List<String> templates = new ArrayList<>();
        int houses = switch (tier) {
            case HAMLET -> 2; case TOWN -> 4; case CITY -> 8; case NONE -> 0;
        };
        // §68 (1.5.34, A4a): the density rule — at TOWN+ a remaining housing
        // deficit of 4+ (the threaded citizens − housed counts) is covered by
        // ONE apartment block instead of two more houses; smaller deficits,
        // and every unthreaded (0/0) call, still draw houses exactly as
        // before. One apartment per queue; completed apartments net out
        // through the callers' completed-template subtraction like houses.
        if ((tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY)
                && SeatMath.apartmentForDeficit(SeatMath.housingDeficit(citizens, housedCitizens))) {
            templates.add("APARTMENT_BLOCK");
            houses -= 2;
        }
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
        // §66 (1.5.24): the TAVERN — the town's social accelerator — stands from
        // HAMLET up, one per town. The ascetic doctrine that removes the market
        // row removes the tavern too (temperance is the doctrine's whole point).
        if (!ascetic) templates.add("TAVERN");
        if (tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY) templates.add("WAREHOUSE");
        // §66 (1.5.24): the HOSPITAL — the town's healing station — is civic
        // infrastructure on the warehouse's tier: TOWN and CITY towns raise one.
        // Smaller towns heal at home, at a temple, or down the road (§58 transport);
        // the settled recovery law (§66.5) keeps them viable without one.
        if (tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY) templates.add("HOSPITAL");
        // §69 (1.5.34, L2/L3): the HOTEL — TOWN-gated like the hospital, queued
        // AFTER the hospital and BEFORE the mercantile hall (nothing a town
        // needs waits behind it). The planner emits at most one per town —
        // the callers' completed-template subtraction nets a standing hotel
        // out (Q2 settled); players may designate more and capacities stack.
        // The ascetic doctrine does NOT remove it: shelter for travellers is
        // hospitality, not indulgence (a named judgment call in the brief).
        if (tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY) templates.add("HOTEL");
        if (doctrine.equals("mercantile")) templates.add("MARKET_HALL");

        String signature = BuildMaterials.styleFor(governmentId).signatureTemplate();
        if (signature != null && tier != PopulationTiers.Tier.HAMLET) templates.add(signature);
        // §68 (1.5.34, S2): the ruler's seat — one per town, TOWN-gated, in
        // the civic tail AFTER the signature building and BEFORE TOWN_HALL:
        // the ruler presides before the hall exists, and prestige never
        // outranks beds, shops, the warehouse or the hospital. The
        // one-per-town subtraction is the callers' completed-template
        // mechanism (plus BuildEngine's hard start guard, S1).
        if (tier == PopulationTiers.Tier.TOWN || tier == PopulationTiers.Tier.CITY) templates.add("RULERS_SEAT");
        if (tier == PopulationTiers.Tier.CITY) templates.add("TOWN_HALL");

        List<Project> queue = new ArrayList<>();
        for (String t : templates) {
            Map<String, Integer> bill = BuildMaterials.bill(t, governmentId);
            queue.add(new Project(t, bill, BuildMaterials.shortfall(bill, storageTotals),
                    BuildMaterials.totalBlocks(bill)));
        }
        return List.copyOf(queue);
    }

    /**
     * §62: how many founding houses a tier-NONE town's queue carries —
     * the UNHOUSED deficit (citizens − citizens holding a bed
     * assignment) at 2 covered citizens per house, rounded up.
     * Zero citizens, or a population already fully housed, need
     * none: the bootstrap never builds ahead of people who exist.
     * Completed houses are netted by the callers' subtraction, not
     * here (see the buildQueue §62 note). Pure, so the semantics
     * pin in tests.
     */
    public static int bootstrapHouses(int citizens, int housedCitizens) {
        int deficit = citizens - Math.max(0, housedCitizens);
        if (deficit <= 0) return 0;
        return (deficit + 1) / 2;
    }

    /**
     * §61 (1.5.20) PLANNED-BUILD RESERVE: the FULL bill (per item, full
     * quantities — never the shortfall) of the first not-yet-completed
     * project in the queue. The §50 surplus exporter reserves the bills
     * of QUEUED + ACTIVE projects, but a build the town merely PLANS
     * next — the planner head, exactly what checkAutoStartScoped would
     * start — reserved nothing, so stock gathered for it sold as
     * "surplus" (live incident 2026-11-29: a full citizen-house bill
     * exported for +22 treasury before any project queued). The
     * completed-template multiset subtraction below mirrors
     * checkAutoStart/checkAutoStartScoped line for line. ONLY the
     * first remaining project's bill is returned — deeper queue
     * entries stay sellable until their own turn comes. Pure:
     * completed counts arrive as a function, so tests pin the
     * selection without a server.
     */
    public static Map<String, Integer> plannedReserve(List<Project> queue,
                                                      java.util.function.ToIntFunction<String> completedCount) {
        if (queue == null || queue.isEmpty()) return Map.of();
        Map<String, Integer> doneCounts = new HashMap<>();
        for (Project p : queue) {
            int done = doneCounts.computeIfAbsent(p.template(), completedCount::applyAsInt);
            if (done > 0) { doneCounts.put(p.template(), done - 1); continue; }
            return p.bill() == null ? Map.of() : Map.copyOf(p.bill());
        }
        return Map.of();
    }
}
