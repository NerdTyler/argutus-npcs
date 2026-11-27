package com.argutus.npcs.logic;

/**
 * NPC-faction internal politics (SPEC §25.9): leader personas and
 * their director-setting effects, coup-chance composition, civil-war
 * split shares, and diplomacy scoring with the kinship lock. The
 * "weaker" handicaps apply to caps/economics/war-with-players —
 * politics is NOT handicapped away. Pure logic, tested.
 */
public final class PoliticsMath {
    private PoliticsMath() {}

    /** Leader policy personas: a leadership change is a persona change is a behavior change. */
    public enum Persona { BUILDER, MERCHANT, MILITANT, MISER, PIOUS, POPULIST }

    /** Director settings a persona produces (multipliers/deltas on the faction's standing settings). */
    public record PersonaEffects(double reserveRatioDelta, double buildCadenceMult, double companyAppetiteMult,
                                 double tollPostureMult, double migrationOpennessMult) {}

    public static PersonaEffects personaEffects(Persona p) {
        return switch (p) {
            case BUILDER -> new PersonaEffects(0.0, 1.25, 0.8, 1.0, 1.0);
            case MERCHANT -> new PersonaEffects(-0.05, 0.9, 1.4, 0.8, 1.2);   // tolls fall, contracts rise
            case MILITANT -> new PersonaEffects(0.05, 0.8, 0.7, 1.1, 0.8);
            case MISER -> new PersonaEffects(0.20, 0.6, 0.5, 1.3, 0.6);       // hoards, builds little, breaks expensive pacts
            case PIOUS -> new PersonaEffects(0.0, 0.9, 0.8, 1.0, 0.9);
            case POPULIST -> new PersonaEffects(-0.10, 1.0, 1.0, 0.7, 1.3);
        };
    }

    /** How leadership legitimately changes, by state form. */
    public static String successionMechanism(String governmentId) {
        if (governmentId == null) return "vote";
        return switch (governmentId.toLowerCase()) {
            case "republic" -> "election";
            case "collective" -> "assembly";
            case "technocracy" -> "council-review";
            case "monarchy" -> "succession";
            case "feudal" -> "lord-moot";
            case "theocracy" -> "conclave";
            case "fascist" -> "purge-or-death";
            case "junta" -> "officer-council";
            case "warband" -> "challenge";
            case "anarchist" -> "rotating-spokesperson";
            case "oligarchy" -> "board-vote";
            default -> "vote";
        };
    }

    /** Base coup propensity by government (daily-cycle composition input). */
    public static double coupBaseRate(String governmentId) {
        if (governmentId == null) return 0.01;
        return switch (governmentId.toLowerCase()) {
            case "junta", "fascist", "warband" -> 0.03;
            case "feudal", "theocracy", "oligarchy" -> 0.015;
            case "collective", "technocracy", "anarchist" -> 0.01;
            case "monarchy", "republic" -> 0.005;
            default -> 0.01;
        };
    }

    /**
     * Daily coup chance: base rate scaled by grievance pressure —
     * leader Dread, unpaid strikes, a lost defensive war, leader
     * atrocity backlash, a MISER leader's swollen personal purse —
     * and damped by cohesion (an ethnostate is harder to coup,
     * mirroring player-faction composition rules). A player-funded
     * "support opposition" contract adds its funding term (deniable;
     * grievance if attributed — runtime concern, the math just adds).
     */
    public static double coupChance(String governmentId, int leaderDread, int strikingCitizens, int totalCitizens,
                                    boolean lostDefensiveWar, boolean leaderAtrocityBacklash,
                                    double leaderPurse, double treasury,
                                    String compositionStatus, double foreignFunding) {
        double pressure = 1.0
                + leaderDread * 0.25
                + (totalCitizens > 0 ? (strikingCitizens / (double) totalCitizens) * 2.0 : 0)
                + (lostDefensiveWar ? 0.75 : 0)
                + (leaderAtrocityBacklash ? 0.5 : 0)
                + (treasury > 0 ? Math.min(1.0, leaderPurse / treasury) * 0.5 : 0)
                + Math.min(1.0, Math.max(0, foreignFunding) / 1000.0) * 0.5;
        double cohesion = "ETHNOSTATE".equalsIgnoreCase(compositionStatus) ? 0.6
                : "DOMINANT".equalsIgnoreCase(compositionStatus) ? 0.85 : 1.0;
        return Math.min(0.5, coupBaseRate(governmentId) * pressure * cohesion);
    }

    public enum CoupOutcome { SUCCESS, FAILED, CIVIL_WAR }

    /** Outcome by roll margin: strong pressure succeeds, middling escalates, weak fails and the plotters pay. */
    public static CoupOutcome coupOutcome(double roll, double chance) {
        if (roll < chance * 0.6) return CoupOutcome.SUCCESS;
        if (roll < chance) return CoupOutcome.CIVIL_WAR;
        return CoupOutcome.FAILED;
    }

    /** Civil-war split: the splinter takes a share of citizens (by home cluster) and edge claims. Returns {splinterCitizens, splinterClaims}. */
    public static int[] splitShares(int citizens, int claims, double splinterFraction) {
        double f = Math.max(0.1, Math.min(0.5, splinterFraction));
        int sc = (int) Math.round(citizens * f);
        int sk = (int) Math.round(claims * f * 0.75); // splinters hold less land per head — edge claims only
        return new int[]{Math.min(sc, Math.max(0, citizens - 1)), Math.min(sk, Math.max(0, claims - 1))};
    }

    /** Daily peace chance rises with exhaustion (treasury + population losses on both sides). */
    public static double peaceChance(double exhaustionFraction) {
        return Math.min(0.4, 0.02 + Math.max(0, exhaustionFraction) * 0.3);
    }

    /**
     * Diplomacy score for alliance proposals (NPC director side):
     * trade volume, migration balance, shared enemies, government
     * compatibility. The kinship lock is absolute and checked first.
     */
    public static boolean kinshipLocked(boolean aEthnostate, String aRace, boolean bEthnostate, String bRace) {
        return aEthnostate && bEthnostate && aRace != null && bRace != null && !aRace.equalsIgnoreCase(bRace);
    }

    public static double diplomacyScore(double tradeVolume, int migrationBalance, int sharedEnemies,
                                        boolean governmentsCompatible) {
        return Math.round((Math.min(40, tradeVolume / 100.0)
                + Math.max(-10, Math.min(20, migrationBalance * 2.0))
                + sharedEnemies * 15.0
                + (governmentsCompatible ? 15.0 : -10.0)) * 100.0) / 100.0;
    }

    /** A full offensive pact is rarer than a standard alliance: higher bar + compatible governments required. */
    public static boolean fullPactEligible(double diplomacyScore, boolean governmentsCompatible, double threshold) {
        return governmentsCompatible && diplomacyScore >= threshold;
    }
}
