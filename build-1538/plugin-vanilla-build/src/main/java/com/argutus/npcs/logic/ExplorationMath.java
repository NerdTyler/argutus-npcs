package com.argutus.npcs.logic;

/**
 * Exploration parties (SPEC §36.3, Tyler ruling 2026-11-28:
 * "the npcs can also participate in the multiple cities but need
 * guards to explore land"). Pure rules: contiguity, the guard
 * gate, travel time, the danger roll and its outcome bands, and
 * party losses. The runtime supplies the roll; every band edge
 * is pinned by tests.
 */
public final class ExplorationMath {
    private ExplorationMath() {}

    public enum Outcome { INTACT, BLOODIED, TURNED_BACK }

    /**
     * A site is contiguous when another of the faction's claims
     * (the center claim itself excluded by the caller) lies within
     * contiguousBlocks of the center. Farther than that, founding
     * needs an exploration party.
     */
    public static boolean requiresParty(double nearestOtherOwnClaimDistance, double contiguousBlocks) {
        return nearestOtherOwnClaimDistance > contiguousBlocks;
    }

    /** The guard gate: an exploration party needs at least minGuards Guard-role NPCs assigned. */
    public static boolean guardGate(int assignedGuards, int minGuards) {
        return assignedGuards >= Math.max(0, minGuards);
    }

    /** Travel time in daily cycles: distance over speed, at least one day. */
    public static int travelDays(double distanceBlocks, double blocksPerDay) {
        if (blocksPerDay <= 0) return 1;
        return Math.max(1, (int) Math.ceil(Math.max(0, distanceBlocks) / blocksPerDay));
    }

    /**
     * Danger chance for a journey: base risk plus distance risk,
     * reduced per escort guard, clamped to [minRisk, maxRisk].
     * Guards matter — every escort shaves the chance.
     */
    public static double riskChance(double distanceBlocks, int guards, double baseRisk,
                                    double riskPer1000Blocks, double guardReduction,
                                    double minRisk, double maxRisk) {
        double risk = baseRisk + Math.max(0, distanceBlocks) / 1000.0 * riskPer1000Blocks
                - Math.max(0, guards) * guardReduction;
        return Math.max(minRisk, Math.min(maxRisk, risk));
    }

    /**
     * Resolve a journey roll in [0,1): the worst 40% of the risk
     * band turns the party back; the rest of the band arrives
     * bloodied; at/above the risk the party arrives intact.
     */
    public static Outcome outcome(double roll, double risk) {
        double r = Math.max(0, Math.min(1, risk));
        if (roll < r * 0.4) return Outcome.TURNED_BACK;
        if (roll < r) return Outcome.BLOODIED;
        return Outcome.INTACT;
    }

    /**
     * Non-guard losses by outcome: intact loses nobody; bloodied
     * loses a third (at least one when there is anyone to lose);
     * turned back loses half. Guards are never counted here — the
     * escort's job is to be the ones who come home.
     */
    public static int losses(int nonGuardMembers, Outcome outcome) {
        int n = Math.max(0, nonGuardMembers);
        return switch (outcome) {
            case INTACT -> 0;
            case BLOODIED -> n == 0 ? 0 : Math.max(1, n / 3);
            case TURNED_BACK -> n / 2;
        };
    }

    /** Food the party carries: per-member units for the whole party (settlers + guards + leader). */
    public static int foodNeeded(int partyMembers, int foodPerMember) {
        return Math.max(0, partyMembers) * Math.max(0, foodPerMember);
    }
}
