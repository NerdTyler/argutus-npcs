package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Road network math (SPEC §20): segment costs by government style,
 * daily maintenance, and decay stages for unmaintained roads.
 * Roads are built from real materials by workers, segment by segment,
 * like buildings. Their mechanical benefit is NPC-only by design
 * (pathing/worker efficiency); any player speed effect is config-gated
 * OFF by default and OPEN for Tyler (§13 Q13).
 */
public final class RoadPlanner {
    private RoadPlanner() {}

    public record Maintenance(double moneyPerDay, int materialUnitsPerDay) {}

    /** Material bill to build `lengthBlocks` of road under a government's style. */
    public static Map<String, Integer> segmentCost(int lengthBlocks, String governmentId) {
        if (lengthBlocks <= 0) return Map.of();
        BuildMaterials.Style style = BuildMaterials.styleFor(governmentId);
        Map<String, Integer> out = new LinkedHashMap<>();
        out.put(style.roadMaterial(), lengthBlocks * style.roadWidth());
        // Lighting: wide/formal roads get a lantern every 8 blocks, paths a torch every 16.
        int interval = style.roadWidth() >= 2 ? 8 : 16;
        String light = style.roadWidth() >= 2 ? "LANTERN" : "TORCH";
        out.put(light, Math.max(1, lengthBlocks / interval));
        return out;
    }

    /** Daily upkeep for a road of this length: a little money, a trickle of its own material. */
    public static Maintenance maintenance(int lengthBlocks, double moneyPerBlockPerDay, int materialPerBlocksPerDay) {
        if (lengthBlocks <= 0) return new Maintenance(0, 0);
        double money = Math.round(lengthBlocks * moneyPerBlockPerDay * 100.0) / 100.0;
        int material = materialPerBlocksPerDay <= 0 ? 0 : lengthBlocks / materialPerBlocksPerDay;
        return new Maintenance(money, material);
    }

    /**
     * Decay stage for an unmaintained road: 0 = maintained, 1 = worn,
     * 2 = degraded to path, 3 = gone. Visual stages in implementation.
     */
    public static int decayStage(int daysUnmaintained, int daysPerStage) {
        if (daysUnmaintained <= 0 || daysPerStage <= 0) return 0;
        return Math.min(3, daysUnmaintained / daysPerStage);
    }

    /** NPC efficiency bonus percent while travelling/working on a road (config in production use). */
    public static int npcEfficiencyBonusPercent(boolean onRoad, int configBonusPercent) {
        return onRoad ? Math.max(0, configBonusPercent) : 0;
    }
}
