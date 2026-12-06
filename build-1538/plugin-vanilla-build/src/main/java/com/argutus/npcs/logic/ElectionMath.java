package com.argutus.npcs.logic;

import java.util.*;

/**
 * Mayoral elections (SPEC §36.2, Tyler ruling 2026-11-28): pure
 * tally math for ELECTION governments (republic / collective /
 * oligarchy). Citizens vote by simple scoring, players vote by
 * ballot; every tie-break is deterministic and documented here.
 */
public final class ElectionMath {
    private ElectionMath() {}

    /** Challenger baseline: a candidate with no record scores this with the citizens. */
    public static final double CHALLENGER_BASELINE = 0.5;
    /** Small incumbency bonus added to the sitting mayor's citizen score. */
    public static final double INCUMBENCY_BONUS = 0.05;

    /**
     * One candidate. Satisfaction inputs (paid/fed/housed ratios of
     * the town, 0..1) are only meaningful for the incumbent — they
     * are the record the citizens judge; challengers run on the
     * baseline.
     */
    public record Candidate(String key, boolean player, String name, double purse, boolean companyOwner,
                            boolean incumbent, double paidRatio, double fedRatio, double housedRatio) {}

    /**
     * Oligarchy candidacy gate (SPEC §36.2): purse at/over the
     * threshold, or a company owner. The runtime passes the real
     * threshold only for oligarchy (see {@link #oligarchyGateApplies})
     * and 0 otherwise — a threshold of 0 means open candidacy.
     */
    public static boolean candidacyEligible(Candidate c, TownMath.SelectionMode mode, double oligarchyPurseThreshold) {
        if (mode != TownMath.SelectionMode.ELECTION) return true;
        if (oligarchyPurseThreshold <= 0) return true;
        return c.purse() >= oligarchyPurseThreshold || c.companyOwner();
    }

    /** A finite threshold applies only for oligarchy; republic/collective pass 0 (open candidacy). */
    public static boolean oligarchyGateApplies(String governmentId) {
        return governmentId != null && governmentId.equalsIgnoreCase("oligarchy");
    }

    /**
     * The citizen score of a candidate: the incumbent is judged on
     * the town's satisfaction (mean of paid/fed/housed, clamped
     * 0..1) plus the incumbency bonus; a challenger scores the
     * flat baseline. A well-run town re-elects; a badly-run one
     * (satisfaction under the baseline) flips to the challenger.
     */
    public static double citizenScore(Candidate c) {
        if (!c.incumbent()) return CHALLENGER_BASELINE;
        double sat = (clamp01(c.paidRatio()) + clamp01(c.fedRatio()) + clamp01(c.housedRatio())) / 3.0;
        return sat + INCUMBENCY_BONUS;
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }

    public record Result(String winnerKey, Map<String, Integer> totals, Map<String, Integer> citizenVotes) {}

    /**
     * Tally an election. Citizen votes: the whole citizen bloc goes
     * to the top citizen-score candidate(s); on a top tie the bloc
     * splits as evenly as possible, remainder one each in
     * deterministic candidate order (name A→Z, then key). Player
     * votes add 1 per ballot (ballots naming non-candidates are
     * ignored). Winner: highest total; ties break by higher citizen
     * score, then incumbency, then name A→Z, then key A→Z.
     * Returns a null winner when there are no candidates.
     */
    public static Result tally(List<Candidate> candidates, int citizenVoters, Collection<String> playerBallots) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        Map<String, Integer> citizenVotes = new LinkedHashMap<>();
        if (candidates == null || candidates.isEmpty()) return new Result(null, totals, citizenVotes);
        List<Candidate> ordered = new ArrayList<>(candidates);
        ordered.sort(Comparator.comparing(Candidate::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Candidate::key));
        for (Candidate c : ordered) { totals.put(c.key(), 0); citizenVotes.put(c.key(), 0); }
        // Citizen bloc to the top scorer(s).
        double top = Double.NEGATIVE_INFINITY;
        for (Candidate c : ordered) top = Math.max(top, citizenScore(c));
        List<Candidate> leaders = new ArrayList<>();
        for (Candidate c : ordered) if (Math.abs(citizenScore(c) - top) < 1e-9) leaders.add(c);
        int voters = Math.max(0, citizenVoters);
        int each = leaders.isEmpty() ? 0 : voters / leaders.size();
        int remainder = leaders.isEmpty() ? 0 : voters % leaders.size();
        for (int i = 0; i < leaders.size(); i++) {
            int v = each + (i < remainder ? 1 : 0);
            citizenVotes.put(leaders.get(i).key(), v);
            totals.merge(leaders.get(i).key(), v, Integer::sum);
        }
        // Player ballots.
        if (playerBallots != null) for (String b : playerBallots) {
            if (b != null && totals.containsKey(b)) totals.merge(b, 1, Integer::sum);
        }
        // Winner with the documented tie-break chain.
        Candidate winner = null;
        for (Candidate c : ordered) {
            if (winner == null) { winner = c; continue; }
            int t = totals.get(c.key()), tw = totals.get(winner.key());
            if (t != tw) { if (t > tw) winner = c; continue; }
            double s = citizenScore(c), sw = citizenScore(winner);
            if (Math.abs(s - sw) > 1e-9) { if (s > sw) winner = c; continue; }
            if (c.incumbent() != winner.incumbent()) { if (c.incumbent()) winner = c; continue; }
            // ordered is already name/key sorted: the earlier candidate keeps the seat.
        }
        return new Result(winner == null ? null : winner.key(), totals, citizenVotes);
    }
}
