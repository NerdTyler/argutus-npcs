package com.argutus.npcs.logic;

import java.util.*;

/**
 * Dynasty & the line of succession (Tyler 2026-11-27, SPEC §28.13).
 * Children of a player-NPC marriage carry the DYNASTY flag
 * (associated by the player's name) and enter the faction's line
 * of succession — computed PER GOVERNMENT from ONE candidate list,
 * no parallel system: the succession ladder reads this order.
 * THE KIN BONUS is ONE named config value (dynasty.kin-bonus)
 * reused by every consumer. Where heredity IS the system
 * (Monarchy/Feudal/Oligarchy-shares), line position is the bonus
 * and NO extra number is added — never double-counted.
 */
public final class DynastyMath {

    private DynastyMath() {}

    /** A succession candidate. birthOrder: 0 = eldest. officerRank: 0 = none, higher = senior. */
    public record Candidate(String id, boolean playerKin, int birthOrder, int officerRank,
                            boolean faithful, double shareWeight, double skillScore) {}

    /** Governments where heredity is the mechanism itself — position only, no numeric bonus. */
    public static boolean hereditary(String governmentId) {
        String g = governmentId == null ? "" : governmentId.toLowerCase();
        return g.equals("monarchy") || g.equals("feudal") || g.equals("oligarchy");
    }

    /** The single kin-bonus value every consumer reads (config dynasty.kin-bonus). */
    public static double kinBonus(double configValue) {
        return Math.max(0, Math.min(0.5, configValue));
    }


    // ---- THE LINE (bloodline as a tracked object, Tyler 2026-11-27) ----
    /** A marriage (or first child) founds the line; its id derives from the founding player. */
    public static String lineIdFor(String founderPlayerUuid) { return "line:" + founderPlayerUuid; }
    /** House name derives from the player name: "of <Player>'s line". */
    public static String houseName(String founderPlayerName) { return founderPlayerName; }
    /** Line prestige is a RECORD (gazette/dynasty view, event citations) — it NEVER scales the member bonus. The bonus is flat. */
    /**
     * BLOODLINE BONUS — SETTLED (Tyler 2026-11-27): FIXED. Every
     * member of the line carries the same enhancement equally —
     * founder and great-grandchild identical. No compounding, no
     * descent scaling, no dilution. The generation factor is 1.0,
     * always, by law.
     */
    public static double generationFactor(int generation) { return 1.0; }

    // ---- THE TWO CHANNELS (Tyler 2026-11-27): visibly separate, independently expiring ----
    /**
     * CHANNEL 1 — BLOODLINE: fixed, equal, hereditary, rank-blind,
     * permanent. CHANNEL 2 — OFFICE: benefits flow from a parent's
     * CURRENT title (rank steps x config), computed LIVE from the
     * title held right now — dismissal/retirement/death switches it
     * off automatically because nothing is stored. The channels
     * never mix: strip the title and Channel 2 vanishes with
     * Channel 1 untouched; strip the line and the reverse holds.
     */
    public record Channels(double bloodline, double office) {
        public double standing() { return bloodline + office; }
    }

    public static Channels channels(boolean inLine, double kinBonus, int bestTitleSteps, double perStep, double officeCap) {
        double bloodline = inLine ? kinBonus(kinBonus) : 0.0;
        double office = Math.min(Math.max(0, officeCap), Math.max(0, bestTitleSteps) * Math.max(0, perStep));
        return new Channels(bloodline, office);
    }

    // ---- FAMILY LOYALTY (a mechanic, not a sentiment) ----
    /** Kin never join coups/plots against kin — a hard exclusion in politics math. */
    /** Two association tiers (Tyler 2026-11-27): HEIRS in the active line get the STRONGER tier; KIN get the base bonus. */
    public static double effectiveBonus(boolean isHeir, double kinBonus, double heirBonus) {
        return isHeir ? Math.max(kinBonus(kinBonus), kinBonus(heirBonus)) : kinBonus(kinBonus);
    }

    public static boolean canJoinPlotAgainst(boolean relatedToTarget) { return !relatedToTarget; }
    /** Espionage recruitment against one's own house takes the loyalty penalty (and exposure = scandal class). */
    public static double recruitmentChanceVsFamily(double baseChance, double loyaltyPenalty) {
        return Math.max(0.01, baseChance - Math.max(0, loyaltyPenalty));
    }
    /** Migration cohesion: a citizen whose family is in a faction takes a large stay-bonus. */
    public static double migrationStayBonus(boolean familyPresent, double configBonus) {
        return familyPresent ? Math.max(0, configBonus) : 0.0;
    }
    /** An heir's loyalty floor toward the current holder: heirs do not coup their own parent — succession is their road. */
    public static boolean heirCoupsHolder(boolean isHeirOfHolder) { return !isHeirOfHolder; }

    /**
     * Standing score used where the government ranks by score
     * (Junta council, Technocracy candidacy, Warband acceptance,
     * Republic/Collective recognition). Hereditary governments do
     * NOT use this — they order by position (see lineOrder).
     */
    public static double standingScore(String governmentId, Candidate c, double kinBonus) {
        if (hereditary(governmentId)) return 0; // no score — position decides
        String g = governmentId == null ? "" : governmentId.toLowerCase();
        double base = switch (g) {
            case "junta" -> c.officerRank() * 10.0 + (c.playerKin() && c.officerRank() > 0 ? kinBonus * 10.0 : 0.0);
            case "technocracy" -> c.skillScore() + (c.playerKin() ? kinBonus * 2.0 : 0.0); // skills dominate; name is bounded
            case "theocracy" -> (c.faithful() ? 50.0 : 0.0) + (c.playerKin() && c.faithful() ? kinBonus * 20.0 : 0.0);
            case "warband" -> c.officerRank() * 5.0 + (c.playerKin() ? kinBonus * 10.0 : 0.0);
            case "fascist" -> c.officerRank() * 8.0 + (c.playerKin() ? kinBonus * 12.0 : 0.0);
            default -> c.officerRank() * 5.0 + (c.playerKin() ? kinBonus * 10.0 : 0.0); // republic/collective/anarchist: recognition
        };
        return base;
    }

    /**
     * The line of succession for a government, from one candidate
     * list. Recomputed live — change the government, the same
     * family re-orders (a monarchy's crown prince is a republic's
     * famous citizen).
     */
    public static List<String> lineOrder(String governmentId, List<Candidate> candidates, String designatedHeirId) {
        return lineOrder(governmentId, candidates, designatedHeirId, 0.15, 0.25, Set.of());
    }

    public static List<String> lineOrder(String governmentId, List<Candidate> candidates, String designatedHeirId,
                                         double kinBonus, double heirBonus, Set<String> heirIds) {
        String g = governmentId == null ? "" : governmentId.toLowerCase();
        List<Candidate> cs = new ArrayList<>(candidates);
        Comparator<Candidate> byBirth = Comparator.comparingInt(Candidate::birthOrder);
        switch (g) {
            case "monarchy", "feudal" -> {
                // Primogeniture: player-kin by birth order head the line, then non-kin by seniority.
                cs.sort(Comparator.comparing((Candidate c) -> !c.playerKin()).thenComparing(byBirth)
                        .thenComparing(Comparator.comparingInt(Candidate::officerRank).reversed()));
            }
            case "oligarchy" -> {
                // Share weight decides; inherited shares are usually decisive.
                cs.sort(Comparator.comparingDouble(Candidate::shareWeight).reversed().thenComparing(byBirth));
            }
            case "fascist" -> {
                // The leader designates; absent designation, player-kin are the default line ahead of the chain.
                cs.sort(Comparator.comparing((Candidate c) -> designatedHeirId != null && designatedHeirId.equals(c.id()) ? 0
                                : c.playerKin() ? 1 : 2)
                        .thenComparing(byBirth)
                        .thenComparing(Comparator.comparingInt(Candidate::officerRank).reversed()));
            }
            case "anarchist" -> {
                // No succession exists; the "line" is reputation order only (recognition), nothing to inherit.
                cs.sort(Comparator.comparing((Candidate c) -> !c.playerKin()).thenComparing(byBirth));
            }
            default -> {
                // junta/theocracy/republic/collective/technocracy/warband: standing score, kin bonus inside it.
                cs.sort(Comparator.comparingDouble((Candidate c) -> standingScore(g, c,
                                effectiveBonus(heirIds.contains(c.id()), kinBonus, heirBonus))).reversed()
                        .thenComparing(byBirth));
            }
        }
        List<String> out = new ArrayList<>();
        for (Candidate c : cs) out.add(c.id());
        return out;
    }

    /**
     * SUCCESSION STANDING IS MULTI-FACTION (Tyler 2026-11-27): a
     * person's standing is a LIST of per-faction records, never a
     * single-faction field. A child of a cross-faction marriage
     * holds standing in BOTH parents' factions from birth: ACTIVE
     * in the household/citizenship faction, DORMANT in the other
     * (activates on joining/migrating there, or when a succession
     * crisis presses the claim — Crown/Phase 9 rules).
     */
    public record Standing(String factionId, String basis, String kinSource, boolean active) {}

    /** Standings are derived from BIRTH data only — dissolution of the parents' marriage never alters them (you cannot un-birth a lineage). */
    public static List<Standing> standings(String householdFactionId, String otherParentFactionId,
                                           String kinSourceHousehold, String kinSourceOther) {
        List<Standing> out = new ArrayList<>();
        if (householdFactionId != null && !householdFactionId.isBlank())
            out.add(new Standing(householdFactionId, "kin", kinSourceHousehold, true));
        if (otherParentFactionId != null && !otherParentFactionId.isBlank()
                && !otherParentFactionId.equals(householdFactionId))
            out.add(new Standing(otherParentFactionId, "kin", kinSourceOther, false));
        return out;
    }

    /** A dormant standing activates when the person joins/migrates to that faction. */
    public static Standing activate(Standing s, String joinedFactionId) {
        return new Standing(s.factionId(), s.basis(), s.kinSource(), s.factionId().equals(joinedFactionId) || s.active());
    }

    /** A player-kin challenge in a Warband is RIGHTFUL (no grievance); a non-kin challenge is an upstart challenge. */
    public static boolean challengeRightful(String governmentId, boolean challengerIsKin) {
        return !"warband".equalsIgnoreCase(governmentId) || challengerIsKin;
    }
}
