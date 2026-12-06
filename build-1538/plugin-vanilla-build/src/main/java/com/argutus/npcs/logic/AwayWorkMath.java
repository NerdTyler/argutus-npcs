package com.argutus.npcs.logic;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Self-running NPCs (SPEC §37, NPCs 1.5.2 — Tyler's order
 * 2026-11-28 18:39 EST: "make him do it even when i am away, self
 * running"). Pure logic: eligibility, yield math, table parsing,
 * builder budget. The runtime (NpcManager.awayWorkDaily) gathers
 * the facts; this class judges them.
 *
 * THE CONSTRAINT, stated honestly: Minecraft entities do not tick
 * in unloaded chunks, so an NPC nobody is near cannot swing a tool
 * in real time — no plugin can change that without force-loading
 * chunks (a standing performance tax this design refuses). What
 * the codebase already does for caravans and exploration parties
 * is SIMULATE off-screen progress at the daily cycle; away-work is
 * the same pattern applied to labor. Wages are charged daily
 * regardless — before §37 an unwatched NPC was pure cost.
 *
 * THE NO-DOUBLE-DIPPING RULE: a record carries a live-worked flag
 * set by the live work path (doWork / the builder build step).
 * The daily pass simulates ONLY NPCs whose flag is clear, then
 * clears every flag. Live work always wins; simulation is the
 * floor, never a second harvest.
 */
public final class AwayWorkMath {
    private AwayWorkMath() {}

    /** What simulation would do with a role. */
    public enum SimKind { PRODUCTION, BUILDER, CONVERSION, NONE }

    /** Why an NPC is NOT simulated today (NONE = simulated). Checked in declaration order. */
    public enum Exclusion {
        NONE, MASTER_OFF, MODULE_OFF, DIRECTOR_OFF, DEAD_OR_GONE, PRISONER,
        MERCENARY, IN_TRANSIT, CHILD, AGENT, NOT_WORKING, LIVE_WORKED, ROLE_EXCLUDED
    }

    /** Roles whose daily yield is simulated goods (live drop tables distilled, §37.2). */
    public static final Set<String> PRODUCTION_ROLES = Set.of("FARMER", "WOODCUTTER", "FISHER", "MINER", "DIGGER");

    public static SimKind kindForRole(String role) {
        if (role == null) return SimKind.NONE;
        if (PRODUCTION_ROLES.contains(role)) return SimKind.PRODUCTION;
        if ("BUILDER".equals(role)) return SimKind.BUILDER;
        // §40 (1.5.5): the baker simulates as a CONVERSION — he has no yield
        // table; his simulated day transforms real wheat stock into bread
        // (BakerMath), judged by this same eligibility matrix.
        if ("BAKER".equals(role)) return SimKind.CONVERSION;
        return SimKind.NONE;
    }

    /**
     * The eligibility matrix. Facts are gathered by the runtime:
     * masterOn = config workers.away-work.enabled; moduleOn = the
     * citizens/workers module for the record's kind; directorOn =
     * the owning faction's Director away-work switch (absent
     * Director book = ON, the §35 terraform precedent); state/role/
     * ownerType are the record's enum names; inTransit = listed in
     * an exploration party (migration transit rides state DISABLED
     * and is caught by DEAD_OR_GONE); agent = a planted spy on
     * cover (their production is their cover story, not goods).
     */
    public static Exclusion exclusion(boolean masterOn, boolean moduleOn, boolean directorOn,
                                      String state, String role, String ownerType,
                                      boolean liveWorked, boolean child, boolean inTransit, boolean agent) {
        if (!masterOn) return Exclusion.MASTER_OFF;
        if (!moduleOn) return Exclusion.MODULE_OFF;
        if (!directorOn) return Exclusion.DIRECTOR_OFF;
        if ("DEAD".equals(state) || "QUIT".equals(state) || "DISABLED".equals(state)) return Exclusion.DEAD_OR_GONE;
        if ("PRISONER".equals(state)) return Exclusion.PRISONER;
        if ("BAND".equals(ownerType)) return Exclusion.MERCENARY;
        if (inTransit) return Exclusion.IN_TRANSIT;
        if (child) return Exclusion.CHILD;
        if (agent) return Exclusion.AGENT;
        if (!"ACTIVE".equals(state) && !"UNPAID_WARNING".equals(state)) return Exclusion.NOT_WORKING;
        if (liveWorked) return Exclusion.LIVE_WORKED;
        if (kindForRole(role) == SimKind.NONE) return Exclusion.ROLE_EXCLUDED;
        return Exclusion.NONE;
    }

    /**
     * The live level multiplier, mirrored exactly from the live
     * work path (NpcManager.modifiersFor): up to +maxBonusPercent
     * rate at the perk cap, prestige levels past the cap add
     * nothing (LevelCurve.effectiveLevel).
     */
    public static double levelMult(int level, int perkCap, double maxBonusPercent) {
        int cap = Math.max(1, perkCap);
        double frac = Math.min(1.0, (double) LevelCurve.effectiveLevel(level, cap) / cap);
        return 1.0 + frac * Math.max(0.0, maxBonusPercent) / 100.0;
    }

    /**
     * One simulated yield line: round-half-up of
     * base × efficiency × levelMult × traitRateMult, inputs
     * clamped (efficiency to [0,1], multipliers floored at 0,
     * negative base yields 0). Deterministic — no dice in the
     * daily economy if the live tables have none per action.
     */
    public static int yieldAmount(int base, double efficiency, double levelMult, double traitRateMult) {
        if (base <= 0) return 0;
        double eff = Math.max(0.0, Math.min(1.0, efficiency));
        double scaled = base * eff * Math.max(0.0, levelMult) * Math.max(0.0, traitRateMult);
        return (int) Math.round(scaled);
    }

    /**
     * Parse a config yield table: "WHEAT:8,CARROT:4". Malformed
     * entries (no colon, non-numeric or non-positive qty, blank
     * item) are skipped, never fatal — a typo in config costs one
     * item line, not the daily cycle.
     */
    public static Map<String, Integer> parseYieldTable(String spec) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (spec == null || spec.isBlank()) return out;
        for (String part : spec.split(",")) {
            String[] kv = part.split(":");
            if (kv.length != 2) continue;
            String item = kv[0].trim().toUpperCase();
            if (item.isBlank()) continue;
            try {
                int qty = Integer.parseInt(kv[1].trim());
                if (qty > 0) out.put(item, qty);
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /**
     * Built-in daily tables (used when config names none): the
     * live drop tables distilled to one honest day — a farmer's
     * mixed plot, a woodcutter's stack-ish of logs, a fisher's
     * modest catch (live fishing is deliberately modest, §WorkMath),
     * a miner's stone with the ore trickle, a digger's earth.
     * These are BASE amounts, before efficiency/level/trait.
     */
    public static Map<String, Integer> defaultYieldTable(String role) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (role == null) return out;
        switch (role) {
            case "FARMER" -> { out.put("WHEAT", 8); out.put("CARROT", 4); out.put("POTATO", 4); }
            case "WOODCUTTER" -> out.put("OAK_LOG", 10);
            case "FISHER" -> { out.put("COD", 3); out.put("SALMON", 2); }
            case "MINER" -> { out.put("COBBLESTONE", 12); out.put("COAL", 3); out.put("RAW_IRON", 1); }
            case "DIGGER" -> { out.put("DIRT", 12); out.put("GRAVEL", 3); out.put("SAND", 3); }
            default -> { }
        }
        return out;
    }

    /**
     * The remote build budget for one project for one day: the
     * configured cap, scaled by the NPC-faction build cadence
     * handicap (×0.7 default) for NPC factions, 1.0 for player
     * factions. A positive configured budget never scales below
     * 1 block; a non-positive budget disables the pass.
     */
    public static int builderBudget(int configuredPerDay, double handicapMult) {
        if (configuredPerDay <= 0) return 0;
        double mult = Math.max(0.0, Math.min(1.0, handicapMult));
        return Math.max(1, (int) Math.floor(configuredPerDay * mult));
    }
}
