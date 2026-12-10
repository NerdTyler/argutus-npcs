package com.argutus.npcs.logic;

import java.util.List;
import java.util.Map;

/**
 * Shareholder power (SPEC §92.1, NPCs 1.5.55 — design §19). Pure math:
 * vote quorum/majority by share weight, takeover accumulation pace by
 * government, poison-pill legality, disclosure crossings, dividend
 * pressure. Holdings themselves live in Companies' registry (§19
 * market); the manager reads them reflectively and acts through the
 * Companies 1.3.21 governance seam.
 */
public final class ShareholderMath {
    private ShareholderMath() {}

    public static final List<String> VOTE_KINDS =
            List.of("ceo-removal", "merger", "charter", "dividend");

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static String g(String gov) { return gov == null ? "" : gov.toLowerCase(); }

    /** A holder's stake as a share of outstanding free+escrowed shares. */
    public static double stakeShare(int held, int outstanding) {
        return outstanding <= 0 ? 0 : r4(clamp01((double) Math.max(0, held) / outstanding));
    }

    /** Control needs strictly more than half (Companies control-percent 50). */
    public static boolean isControl(int held, int outstanding) {
        return outstanding > 0 && held * 2 > outstanding;
    }

    /** Shares still needed for control (0 when already controlling). */
    public static int sharesToControl(int held, int outstanding) {
        if (outstanding <= 0) return 0;
        return Math.max(0, outstanding / 2 + 1 - Math.max(0, held));
    }

    /**
     * Vote verdict: quorum is a share of outstanding that must vote;
     * passage needs yes-weight strictly over half the votes cast AND
     * at least the kind's threshold of outstanding (merger/charter are
     * supermajority acts). Returns "PASSED" / "FAILED" / "OPEN".
     */
    public static String verdict(String kind, int yesWeight, int noWeight, int outstanding,
                                 double quorumShare, boolean closed) {
        if (outstanding <= 0) return closed ? "FAILED" : "OPEN";
        int cast = Math.max(0, yesWeight) + Math.max(0, noWeight);
        if (!closed && cast < outstanding * clamp01(quorumShare)) return "OPEN";
        if (cast < outstanding * clamp01(quorumShare)) return "FAILED"; // closed under quorum
        double need = switch (kind == null ? "" : kind.toLowerCase()) {
            case "merger", "charter" -> 0.5;   // half of ALL outstanding must say yes
            default -> 0.25;                    // ceo-removal / dividend: quarter of outstanding
        };
        boolean passed = yesWeight > noWeight && yesWeight >= outstanding * need;
        return passed ? "PASSED" : (closed ? "FAILED" : "OPEN");
    }

    /** Minimum stake to propose a vote, by kind (share of outstanding). */
    public static double proposalThreshold(String kind) {
        return switch (kind == null ? "" : kind.toLowerCase()) {
            case "merger" -> 0.20;
            case "ceo-removal", "charter" -> 0.10;
            default -> 0.05; // dividend
        };
    }

    /**
     * Takeover accumulation pace: shares a raider tries to buy per day
     * as a share of outstanding. Oligarchy is a raiders' market (fast,
     * cheap); Republic disclosure slows accumulation; Collective caps
     * bind in Companies; Fascist strategic firms are state-guarded.
     */
    public static double raidPaceShare(String hostGov) {
        return switch (g(hostGov)) {
            case "oligarchy" -> 0.08;
            case "republic" -> 0.03;      // disclosure law: every crossing is public
            case "collective" -> 0.01;    // private-stake cap country
            case "fascist", "junta" -> 0.02;
            case "anarchist" -> 0.06;     // no state, no disclosure, no defence but the pill
            default -> 0.04;
        };
    }

    /** Raid budget: capped slice of acquirer treasury above reserve. */
    public static double raidBudget(double treasury, double reserve, double percentCap, double flatCap) {
        double above = Math.max(0, treasury - Math.max(0, reserve));
        return Math.round(Math.min(above * clamp01(percentCap), Math.max(0, flatCap)) * 100.0) / 100.0;
    }

    /** Disclosure crossing: Republic law announces stake bands crossed upward. */
    public static int disclosureBand(double stakeShare) {
        if (stakeShare >= 0.5) return 50;
        if (stakeShare >= 0.25) return 25;
        if (stakeShare >= 0.10) return 10;
        if (stakeShare >= 0.05) return 5;
        return 0;
    }

    public static boolean disclosureRequired(String hostGov) {
        return g(hostGov).equals("republic") || g(hostGov).equals("technocracy");
    }

    /**
     * Poison-pill charter defence where law allows: Republic/Oligarchy/
     * Monarchy/Feudal/Technocracy/Theocracy charters may carry the
     * clause; Collective (cap already binds), Fascist/Junta (state
     * decides), Warband and Anarchist (no charter law) may not.
     */
    public static boolean poisonPillLawful(String hostGov) {
        return switch (g(hostGov)) {
            case "republic", "oligarchy", "monarchy", "feudal", "technocracy", "theocracy" -> true;
            default -> false;
        };
    }

    /** Raider stake share that triggers an adopted poison pill. */
    public static double poisonPillTriggerShare() { return 0.20; }

    /**
     * Dividend-vs-reinvestment pressure: large holders press the payout
     * ratio toward their preference. MISER/GREEDY holders want cash out;
     * PRAGMATIST holders split; principled/zealot holders reinvest.
     * Returns the pressured ratio move for one day, capped.
     */
    public static double dividendPressureMove(double currentRatio, Map<String, Integer> holdings,
                                              Map<String, String> traitByKey, int outstanding,
                                              double largeHolderShare, double maxDailyMove) {
        if (outstanding <= 0 || holdings == null) return 0;
        double weightedWant = 0, weight = 0;
        for (var e : holdings.entrySet()) {
            double share = stakeShare(e.getValue(), outstanding);
            if (share < largeHolderShare) continue;
            String trait = traitByKey == null ? "" : String.valueOf(traitByKey.getOrDefault(e.getKey(), ""));
            double want = switch (trait.toUpperCase()) {
                case "MISER", "GREEDY" -> 0.9;
                case "PRAGMATIST", "POPULIST" -> 0.5;
                case "PRINCIPLED", "ZEALOT", "HONEST" -> 0.1;
                default -> 0.4;
            };
            weightedWant += want * share;
            weight += share;
        }
        if (weight <= 0) return 0;
        double target = weightedWant / weight;
        double move = target - clamp01(currentRatio);
        double cap = Math.max(0, maxDailyMove);
        return r4(Math.max(-cap, Math.min(cap, move)));
    }

    /** NPC investor = citizen holder at/over the large-holder share (private official, §9). */
    public static boolean isLargeHolder(int held, int outstanding, double largeHolderShare) {
        return stakeShare(held, outstanding) >= largeHolderShare && held > 0;
    }
}
