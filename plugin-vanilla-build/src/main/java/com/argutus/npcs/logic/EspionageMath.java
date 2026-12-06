package com.argutus.npcs.logic;

import java.util.List;

/**
 * Espionage (SPEC §25.11): the citizen-agent layer politics, ideology,
 * faith and Crown consume. Pure logic, tested.
 *
 * LOCKED RULES, structural here:
 * - There is NO assassination mission: the Mission enum is the whole
 *   vocabulary — observation, theft, sabotage, influence only.
 * - Reports are BANDED, never exact, above RESIDENT (public facts).
 * - Theft is a transfer (amount is bounded by what the target holds).
 * - Sabotage loss is bounded by config caps.
 * - A Director-controlled faction runs NO offensive mission against a
 *   PLAYER faction: defensive observation only (directorAllowed).
 *
 * Access levels align with Factions' EspionageAccess enum
 * (NONE / RESIDENT / WORKER / OFFICER) — same names, same depth order.
 */
public final class EspionageMath {
    private EspionageMath() {}

    public enum Access {
        NONE, RESIDENT, WORKER, OFFICER;
        public int depth() { return ordinal(); }
        public static Access fromDepth(int depth) {
            return switch (Math.max(0, Math.min(3, depth))) {
                case 1 -> RESIDENT; case 2 -> WORKER; case 3 -> OFFICER; default -> NONE;
            };
        }
        public static Access best(Access a, Access b) {
            if (a == null) return b == null ? NONE : b;
            if (b == null) return a;
            return a.ordinal() >= b.ordinal() ? a : b;
        }
        /** Parse a Factions-side level name ("" / unknown = NONE). */
        public static Access parse(String name) {
            if (name == null || name.isBlank()) return NONE;
            try { return valueOf(name.trim().toUpperCase()); } catch (IllegalArgumentException e) { return NONE; }
        }
    }

    /** The complete mission vocabulary. NO assassination exists — by construction. */
    public enum Mission {
        OBSERVE, STEAL_FUNDS, STEAL_DOCUMENTS, SABOTAGE, BOOST;
        /** Offensive = anything beyond defensive observation (the Director-vs-players line). */
        public boolean offensive() { return this != OBSERVE; }
        public static Mission parse(String s) {
            if (s == null || s.isBlank()) return OBSERVE;
            try { return valueOf(s.trim().toUpperCase().replace('-', '_')); }
            catch (IllegalArgumentException e) { return null; }
        }
    }

    // ---------- access deepening ----------

    /** Cover deepens with time planted: RESIDENT at once, WORKER / OFFICER after the configured days. */
    public static Access accessForDays(int daysInCover, int workerAfterDays, int officerAfterDays) {
        if (daysInCover < 0) return Access.NONE;
        if (daysInCover >= Math.max(1, officerAfterDays)) return Access.OFFICER;
        if (daysInCover >= Math.max(1, workerAfterDays)) return Access.WORKER;
        return Access.RESIDENT;
    }

    // ---------- banded reports ----------

    /** A banded fact: [value-width, value+width], never below zero. The true value is inside — for HONEST reports. */
    public static double[] band(double value, double width) {
        double w = Math.max(0, width);
        return new double[]{Math.max(0, value - w), value + w};
    }

    /** Width of a banded fact at an access level: percent of the value (RESIDENT public facts are exact = width 0). */
    public static double bandWidth(double value, Access access, double workerPercent, double officerPercent) {
        if (access == null || access == Access.NONE || access == Access.RESIDENT) return 0;
        double pct = access == Access.OFFICER ? Math.max(0, officerPercent) : Math.max(0, workerPercent);
        return Math.max(1, value * pct);
    }

    /** Stale reports DECAY: the band widens with age (fraction of the original width per day). */
    public static double decayedWidth(double baseWidth, int ageDays, double widenPerDayFraction) {
        if (baseWidth <= 0) return 0;
        return baseWidth * (1.0 + Math.max(0, ageDays) * Math.max(0, widenPerDayFraction));
    }

    public static boolean stale(int ageDays, int staleDays) { return ageDays > Math.max(0, staleDays); }

    /**
     * A FALSE band (double-agent product): same width, shifted so the
     * true value falls OUTSIDE it — plausible, wrong, and marked only
     * in the internal store flag the handler never sees.
     */
    public static double[] falseBand(double value, double width) {
        double w = Math.max(1, width);
        if (value >= 2 * w + 10) return new double[]{Math.max(0, value - 2 * w - 5 - w), value - w - 5};
        return new double[]{value + w + 5, value + 3 * w + 5};
    }

    /** Report topics an access level may produce. */
    public static List<String> topicsFor(Access access) {
        if (access == null) return List.of();
        return switch (access) {
            case NONE -> List.of();
            case RESIDENT -> List.of("PUBLIC");
            case WORKER -> List.of("PUBLIC", "TREASURY", "STOCKPILE");
            case OFFICER -> List.of("PUBLIC", "TREASURY", "STOCKPILE", "GARRISON", "IDEOLOGY_FAITH");
        };
    }

    // ---------- Crown fog contract ----------

    /** Fog width per access (Crown §C3): deep access = narrow band; NO access = negative (no data). */
    public static double fogWidth(Access access, double residentWidth, double workerWidth, double officerWidth) {
        if (access == null) return -1;
        return switch (access) {
            case NONE -> -1;
            case RESIDENT -> residentWidth;
            case WORKER -> workerWidth;
            case OFFICER -> officerWidth;
        };
    }

    // ---------- missions ----------

    /** Theft is a TRANSFER: bounded by the target's actual treasury and the config cap. Never a faucet. */
    public static double stealAmount(double targetTreasury, double percent, double cap) {
        if (targetTreasury <= 0) return 0;
        return Math.floor(Math.min(targetTreasury * Math.max(0, percent), Math.max(0, cap)) * 100.0) / 100.0;
    }

    /** Sabotage is BOUNDED: a percent of the stockpile, hard-capped in items. */
    public static int sabotageLoss(int stockpileItems, double percent, int capItems) {
        if (stockpileItems <= 0) return 0;
        int loss = (int) Math.floor(stockpileItems * Math.max(0, percent));
        return Math.max(0, Math.min(Math.min(loss, Math.max(0, capItems)), stockpileItems));
    }

    /** Combined exposure chance for one mission resolution (base risk × target defense multiplier), hard-capped. */
    public static double exposureChance(double baseRisk, double defenseMultiplier) {
        return Math.max(0, Math.min(0.90, baseRisk * Math.max(0, defenseMultiplier)));
    }

    /** Target defense multiplier from guard staffing: each posted guard raises exposure a little. */
    public static double defenseMultiplier(int guardsPosted, double perGuard) {
        return 1.0 + Math.max(0, Math.min(20, guardsPosted)) * Math.max(0, perGuard);
    }

    /**
     * Counter-intelligence sweep catch chance for ONE agent: scaled by
     * guard + investigator staffing, Technocracy surveillance multiplier,
     * Fascist National-Unity citizen-loyalty bonus. Hard-capped.
     */
    public static double sweepCatchChance(int guards, int investigators, double perStaff,
                                          boolean technocracy, double surveillanceMult,
                                          boolean fascist, double loyaltyBonus, double cap) {
        double staff = Math.max(0, guards) + Math.max(0, investigators);
        double chance = staff * Math.max(0, perStaff);
        if (technocracy) chance *= Math.max(1, surveillanceMult);
        if (fascist) chance += Math.max(0, loyaltyBonus);
        return Math.max(0, Math.min(Math.max(0, Math.min(0.95, cap)), chance));
    }

    /** BOOST amplifier: deeper cover pushes ideology/faith harder (channel strength by access depth). */
    public static double boostMultiplier(Access access, double perDepthBonus) {
        if (access == null || access == Access.NONE) return 0;
        return 1.0 + access.depth() * Math.max(0, perDepthBonus);
    }

    // ---------- the Director NEVER rule ----------

    /**
     * Director NEVER (addition): a Director-controlled handler runs NO
     * offensive operation against a PLAYER faction — defensive
     * OBSERVATION only. Player-led handlers (incl. graduated) are free.
     */
    public static boolean directorAllowed(Mission mission, boolean handlerDirectorControlled, boolean targetIsPlayerFaction) {
        if (mission == null) return false;
        if (handlerDirectorControlled && targetIsPlayerFaction) return mission == Mission.OBSERVE;
        return true;
    }
}
