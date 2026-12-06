package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * §M/IA-2 (NPCs 1.5.36, patch N-1) — the Director quest pass's PURE
 * needs→family selection. A quest is a Companies contract family the
 * ArgutusMmo module judges (MMO-DESIGN §10.1/§10.3); this class only
 * decides WHICH family a town's state calls for, builds the reserved
 * description and the registerQuest spec map, and carries the
 * §65.5 runway suspension predicate. No Bukkit, no hooks, no money —
 * every number arrives as an argument (house pure-logic pattern).
 */
public final class QuestNeedsMath {
    private QuestNeedsMath() {}

    /** The quest families this patch posts (MMO-DESIGN §10.3). C3 is ruler-only (no Director need selects it). */
    public enum Family {
        C1("supply-the-house"), C2("clear-the-threat"), C3("guard-the-post"),
        C4("escort-the-pilgrim"), C5("boss-bounty"), F1("war-service");
        private final String label;
        Family(String label) { this.label = label; }
        public String label() { return label; }
        public static Family byCode(String code) {
            if (code == null) return null;
            try { return valueOf(code.trim().toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { return null; }
        }
    }

    /**
     * One town's quest-relevant state, snapshotted by the caller.
     *
     * @param injuredCitizens   citizens of the town's faction currently injured (§66)
     * @param guardPressure     a guard-pressure state exists (injured guards / grievances held)
     * @param foodDays          food-days on hand for the faction (dashboard read)
     * @param foodReserveDays   the reserve the Director defends (director.food-reserve-days)
     * @param stockNeed         a hospital/tavern stock need stands (flavour-scale, C1)
     * @param pilgrimCitizen    a citizen of this faction with a pilgrimage in progress, or null
     * @param atWar             the faction is in a declared war (F1 eligibility)
     * @param bossId            the designated site boss id from config ("" = none designated)
     * @param bossExists        MmoHook.encounterSourceExists(bossId) — C5 stays dormant while false
     * @param enabledFamilies   family codes enabled in config (quests.families.*)
     */
    public record Needs(int injuredCitizens, boolean guardPressure, int foodDays, int foodReserveDays,
                        boolean stockNeed, UUID pilgrimCitizen, boolean atWar,
                        String bossId, boolean bossExists, Set<String> enabledFamilies) {
        public boolean familyEnabled(Family f) {
            return enabledFamilies == null || enabledFamilies.contains(f.name());
        }
    }

    /**
     * Selection, in commission urgency order: a pilgrim already on the
     * road (C4, one-shot — the road ends whether or not anyone posts)
     * outranks a standing threat (C2), which outranks the house's
     * stores (C1); war service (F1) and a boss bounty (C5) follow.
     * C3 is never Director-selected: no need state names a watch.
     */
    public static Optional<Family> select(Needs n) {
        if (n == null) return Optional.empty();
        if (n.pilgrimCitizen() != null && n.familyEnabled(Family.C4)) return Optional.of(Family.C4);
        if ((n.injuredCitizens() > 0 || n.guardPressure()) && n.familyEnabled(Family.C2)) return Optional.of(Family.C2);
        if ((n.foodDays() < n.foodReserveDays() || n.stockNeed()) && n.familyEnabled(Family.C1)) return Optional.of(Family.C1);
        if (n.atWar() && n.familyEnabled(Family.F1)) return Optional.of(Family.F1);
        if (n.bossExists() && n.bossId() != null && !n.bossId().isBlank() && n.familyEnabled(Family.C5)) return Optional.of(Family.C5);
        return Optional.empty();
    }

    /** §65.5 runway suspension — the SAME predicate the §72 bonus beat suspends on (LoyaltyBonusMath.suspended). */
    public static boolean suspended(int runwayDays, int thresholdDays) {
        return LoyaltyBonusMath.suspended(runwayDays, thresholdDays);
    }

    /** Families a ruler may commission manually, judged against the same town state (C3 always; C5/F1 are not ruler-town families here). */
    public static boolean manualApplicable(Family f, Needs n) {
        if (f == null) return false;
        return switch (f) {
            case C1, C3 -> true;
            case C2 -> n != null && (n.injuredCitizens() > 0 || n.guardPressure());
            case C4 -> n != null && n.pilgrimCitizen() != null;
            case C5, F1 -> false;
        };
    }

    /** The reserved board description, EXACTLY "Quest: <FAMILY> — <town name>" (§10.1 family keying). */
    public static String description(Family f, String townName) {
        return "Quest: " + f.name() + " — " + (townName == null ? "" : townName);
    }

    /**
     * The registerQuest spec map (Map<String,String>) for a family.
     * Point specs ride the house LocRef shape ("world;x;y;z").
     */
    public static Map<String, String> spec(Family f, String townCenterRef, int radius, int count,
                                           UUID pilgrimCitizen, String item, int amount,
                                           String bossId, UUID posterFactionId) {
        Map<String, String> s = new LinkedHashMap<>();
        s.put("family", f.name());
        switch (f) {
            case C1 -> { s.put("item", item == null ? "" : item); s.put("amount", String.valueOf(Math.max(1, amount))); }
            case C2 -> {
                s.put("point", townCenterRef == null ? "" : townCenterRef);
                s.put("radius", String.valueOf(Math.max(1, radius)));
                s.put("count", String.valueOf(Math.max(1, count)));
            }
            case C3 -> {
                s.put("point", townCenterRef == null ? "" : townCenterRef);
                s.put("radius", String.valueOf(Math.max(1, radius)));
            }
            case C4 -> {
                s.put("citizenId", pilgrimCitizen == null ? "" : pilgrimCitizen.toString());
                s.put("radius", String.valueOf(Math.max(1, radius)));
            }
            case C5 -> s.put("bossId", bossId == null ? "" : bossId);
            case F1 -> {
                s.put("posterFactionId", posterFactionId == null ? "" : posterFactionId.toString());
                s.put("count", String.valueOf(Math.max(1, count)));
            }
        }
        return s;
    }
}
