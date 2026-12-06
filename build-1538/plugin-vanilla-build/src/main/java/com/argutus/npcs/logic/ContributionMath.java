package com.argutus.npcs.logic;

/**
 * Phase 9 NPC-faction membership math (SPEC §25): contribution
 * scoring for players who join an NPC faction, promotion
 * eligibility, demotion warrants, and the Director / Leader /
 * Regency control state machine. Pure logic, tested. Runtime lands
 * with the Phase 9 NPC-factions build; 1.0 does not wire this.
 */
public final class ContributionMath {
    private ContributionMath() {}

    /** Contribution sources, all read from existing records (tenure, taxes, contracts, supply plaques, caravan work, defense). */
    public record Sources(int tenureDays, double taxesPaid, int contractsCompleted,
                          int materialsSupplied, int caravanRuns, int defenseActions) {}

    /** Point weights per source (config defaults in SPEC §25). */
    public record Weights(double tenurePerDay, double taxPerUnit, double perContract,
                          double perMaterialUnit, double perCaravanRun, double perDefenseAction) {
        public static Weights defaults() { return new Weights(2, 0.01, 25, 0.1, 15, 20); }
    }

    public static double score(Sources s, Weights w) {
        return Math.round((s.tenureDays() * w.tenurePerDay()
                + s.taxesPaid() * w.taxPerUnit()
                + s.contractsCompleted() * w.perContract()
                + s.materialsSupplied() * w.perMaterialUnit()
                + s.caravanRuns() * w.perCaravanRun()
                + s.defenseActions() * w.perDefenseAction()) * 100.0) / 100.0;
    }

    /** Promotion needs BOTH the points and the minimum tenure — a fresh join cannot graduate quickly. */
    public static boolean promotionEligible(double score, int tenureDays, double threshold, int minTenureDays) {
        return score >= threshold && tenureDays >= Math.max(0, minTenureDays);
    }

    /** The existing Factions rank ladder, NPC-faction flavor. */
    public static String nextRank(String current) {
        if (current == null) return "MEMBER";
        return switch (current.toUpperCase()) {
            case "RECRUIT" -> "MEMBER";
            case "MEMBER" -> "OFFICER";
            case "OFFICER" -> "LEADER";
            default -> current.toUpperCase();
        };
    }

    /** Demotion is never arbitrary: atrocity/outlaw status, or long inactivity — nothing else. */
    public static boolean demotionWarranted(boolean atrocityOrOutlaw, int inactiveDays, int inactivityLimitDays) {
        return atrocityOrOutlaw || inactiveDays >= Math.max(1, inactivityLimitDays);
    }

    /** Who holds executive control of an NPC faction. */
    public enum Control { DIRECTOR, PLAYER_LEADER, REGENCY }

    /**
     * State machine: before graduation the Director rules. After
     * graduation the player-leader rules — until inactivity past the
     * regency threshold hands executive control back to the Director
     * as REGENT (claims frozen, no expansion, no wars) until the
     * leader returns or abdicates (abdication = back to DIRECTOR).
     */
    public static Control controlFor(boolean graduated, boolean leaderAbdicated, int leaderInactiveDays, int regencyAfterDays) {
        if (!graduated || leaderAbdicated) return Control.DIRECTOR;
        if (leaderInactiveDays >= Math.max(1, regencyAfterDays)) return Control.REGENCY;
        return Control.PLAYER_LEADER;
    }

    /** Insider Dread: a member's atrocities against the faction's own citizens count toward the expulsion vote. */
    public static boolean expulsionVoteTriggered(int insiderDread, int threshold) {
        return insiderDread >= Math.max(1, threshold);
    }
}
