package com.argutus.npcs.logic;

/**
 * Political parties (SPEC §90.3, NPCs 1.5.53 — design §15). Pure
 * math: movement formalization threshold, membership, donations
 * (honour vs scandal by government), referendum campaign spend-vs-
 * spend, ban/absorb/buy/split, party power, lobbying routed to a
 * party (cheaper, leader may pocket it — §9 corruption).
 */
public final class PartyMath {
    private PartyMath() {}

    private static double r4(double v) { return Math.round(v * 10000.0) / 10000.0; }
    private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }

    /** A movement at/over threshold formalizes (one party per platform per faction). */
    public static boolean formationEligible(double sympathyShare, double threshold,
                                            boolean partyExistsForPlatform, int citizens, int minCitizens) {
        return sympathyShare >= threshold && !partyExistsForPlatform && citizens >= minCitizens;
    }

    /** Initial state by government: banned where opposition is crime/heresy, absorbed in Collective. */
    public static String initialState(String gov, String platformGov) {
        if (gov == null) return "ACTIVE";
        String g = gov.toLowerCase();
        boolean opposition = platformGov != null && !platformGov.equalsIgnoreCase(g);
        if (!opposition) return "ACTIVE";
        return switch (g) {
            case "fascist", "junta", "theocracy" -> "BANNED";
            case "collective" -> "ABSORBED";
            default -> "ACTIVE";
        };
    }

    public static boolean banEligible(String gov) {
        return gov != null && switch (gov.toLowerCase()) {
            case "fascist", "junta", "theocracy", "monarchy", "feudal" -> true;
            default -> false;
        };
    }

    public static boolean absorbEligible(String gov) {
        return gov != null && gov.equalsIgnoreCase("collective");
    }

    /** Oligarchy buys parties; price scales with power. */
    public static double buyPrice(double treasury, int membership, double sympathyShare) {
        return r2(500 + Math.max(0, treasury) * 0.5 + Math.max(0, membership) * 25
                + Math.max(0, sympathyShare) * 10);
    }

    /** Membership implied by sympathy share of the citizenry. */
    public static int membershipFromShare(int citizens, double sympathyShare) {
        return (int) Math.max(0, Math.round(Math.max(0, citizens) * Math.max(0, Math.min(100, sympathyShare)) / 100.0));
    }

    /** Party power measure, §7-shaped: treasury + members + sympathy. */
    public static double power(double treasury, int membership, double sympathyShare) {
        return r2(Math.max(0, treasury) + Math.max(0, membership) * 100.0
                + Math.max(0, sympathyShare) * 20.0);
    }

    /**
     * Referendum campaign: spend vs spend. Net sympathy points toward
     * the platform; opposing spend blunts, never reverses below zero
     * for the spender (their own campaign still ran).
     */
    public static double campaignPoints(double spend, double opposingSpend, double pointsPerSqrt, double cap) {
        if (spend <= 0) return 0;
        double net = Math.sqrt(spend) - 0.5 * Math.sqrt(Math.max(0, opposingSpend));
        return r4(Math.max(0, Math.min(Math.max(0, cap), net * Math.max(0, pointsPerSqrt))));
    }

    /** Daily campaign spend from treasury above a reserve, capped. */
    public static double campaignSpend(double treasury, double reserve, double percentCap, double flatCap) {
        double above = treasury - Math.max(0, reserve);
        if (above <= 0) return 0;
        return r2(Math.min(above * Math.max(0, percentCap), Math.max(0, flatCap)));
    }

    /** Donation honour by government: open where parties are legal, scandal where banned. */
    public static double donationHonour(double amount, String gov, String partyState) {
        if (amount <= 0) return 0;
        if ("BANNED".equals(partyState)) return -r4(Math.min(2.0, Math.sqrt(amount) * 0.03));
        double mult = switch (gov == null ? "" : gov.toLowerCase()) {
            case "republic", "oligarchy" -> 1.0;
            case "collective" -> 0.3;
            case "fascist", "junta", "theocracy" -> 0.2;
            default -> 0.6;
        };
        return r4(Math.min(2.0, Math.sqrt(amount) * 0.03) * mult);
    }

    /** Split on scandal: splinter takes this share of treasury/membership. */
    public static double splitShare(int scandals, double leaderSusceptibility) {
        return r4(Math.max(0.2, Math.min(0.6, 0.25 + Math.max(0, scandals) * 0.1
                + Math.max(0, Math.min(1, leaderSusceptibility)) * 0.15)));
    }

    public static boolean splitDue(int scandals, int scandalThreshold, double roll, double splitChance) {
        return scandals >= scandalThreshold && roll < splitChance;
    }

    /**
     * Lobbying routed to a party: cheaper sympathy (multiplier > 1)
     * but the leader pockets a susceptibility-scaled slice (§9).
     * Returns {effectiveSpend, pocketed}.
     */
    public static double[] lobbyToParty(double spend, double leaderSusceptibility, double pocketCapShare) {
        double pocketShare = Math.min(Math.max(0, pocketCapShare),
                Math.max(0, Math.min(1, leaderSusceptibility)) * 0.5);
        double pocketed = r2(Math.max(0, spend) * pocketShare);
        return new double[]{r2(Math.max(0, spend) - pocketed), pocketed};
    }

    public static double lobbyToPartyMultiplier() { return 1.25; }

    /** Candidate strength for elections: membership + treasury + leader level. */
    public static double candidateScore(int membership, double treasury, int leaderLevel) {
        return r4(Math.log1p(Math.max(0, membership)) + Math.sqrt(Math.max(0, treasury)) * 0.01
                + Math.max(0, leaderLevel) * 0.1);
    }
}
