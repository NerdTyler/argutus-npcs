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

    // ---------- §25.10 player suffrage: franchise + tally (Phase 9 wave 2) ----------

    /** Who may cast a ballot in a faction of this government. */
    public enum Franchise { ALL, OFFICERS, STATE_FAITH, COUNCIL_SCORE, NONE }

    /** §25.2 ladder level: RECRUIT 0, MEMBER 1, OFFICER 2, LEADER 3 (unknown = -1). */
    public static int rankLevel(String rank) {
        if (rank == null) return -1;
        return switch (rank.toUpperCase()) {
            case "RECRUIT" -> 0;
            case "MEMBER" -> 1;
            case "OFFICER" -> 2;
            case "LEADER" -> 3;
            default -> -1;
        };
    }

    /**
     * The franchise gate (SPEC §25.10 table). Faith present assumed;
     * use the 5-arg form for the Theocracy fallback and the Junta
     * military-rank rule.
     */
    public static Franchise franchiseFor(String governmentId, String rank, boolean ofStateFaith) {
        return franchiseFor(governmentId, rank, ofStateFaith, true, "");
    }

    /**
     * Full gate: Theocracy without ArgutusFaith falls back to
     * officer+ (no faith data exists to gate on); Junta council
     * votes belong to enlisted officers Lieutenant+ on the Military
     * ladder (militaryRank from Factions' MilitaryHook; empty when
     * the hook is absent, in which case the §25.2 rank gate applies).
     * Fascist/Monarchy/Warband hold NO ballots — NONE for everyone.
     */
    public static Franchise franchiseFor(String governmentId, String rank, boolean ofStateFaith,
                                         boolean faithPresent, String militaryRank) {
        if (governmentId == null) return Franchise.NONE;
        int lvl = rankLevel(rank);
        return switch (governmentId.toLowerCase()) {
            case "republic", "collective", "anarchist" -> lvl >= 0 ? Franchise.ALL : Franchise.NONE;
            case "technocracy" -> lvl >= 0 ? Franchise.COUNCIL_SCORE : Franchise.NONE;
            case "feudal" -> lvl >= 2 ? Franchise.OFFICERS : Franchise.NONE;
            case "theocracy" -> faithPresent
                    ? (ofStateFaith && lvl >= 0 ? Franchise.STATE_FAITH : Franchise.NONE)
                    : (lvl >= 2 ? Franchise.OFFICERS : Franchise.NONE);
            case "junta" -> {
                if (militaryRank != null && !militaryRank.isBlank()) {
                    yield militaryRankLevel(militaryRank) >= militaryRankLevel("LIEUTENANT")
                            ? Franchise.OFFICERS : Franchise.NONE;
                }
                yield lvl >= 2 ? Franchise.OFFICERS : Franchise.NONE;
            }
            case "oligarchy" -> lvl >= 2 ? Franchise.OFFICERS : Franchise.NONE; // board vote (§25.9)
            default -> Franchise.NONE; // fascist, monarchy, warband + unknown: no ballots exist
        };
    }

    /** Military ladder level for the Junta gate (Factions MilitaryMath.Rank order). */
    public static int militaryRankLevel(String militaryRank) {
        if (militaryRank == null) return -1;
        return switch (militaryRank.toUpperCase()) {
            case "RECRUIT" -> 0;
            case "PRIVATE" -> 1;
            case "CORPORAL" -> 2;
            case "SERGEANT" -> 3;
            case "LIEUTENANT" -> 4;
            case "CAPTAIN" -> 5;
            case "COMMANDER" -> 6;
            case "GENERAL" -> 7;
            default -> -1;
        };
    }

    public static boolean canVote(Franchise f) { return f != null && f != Franchise.NONE; }

    /**
     * The count (SPEC §25.10): citizen population-share BLOCS are
     * computed FIRST, player ballots are added AFTER as individual
     * votes, and the turnout split is preserved in the result.
     * NO PLAYER PRIVILEGE: a player's ballot is exactly one vote —
     * never weighted, never a tiebreaker; if the citizen blocs
     * outvote the players, {@code citizensPrevailed} says so and the
     * result stands. Abstentions are counted as abstentions.
     */
    public record TallyResult(java.util.Map<String, Integer> totals,
                              java.util.Map<String, Integer> citizenTotals,
                              java.util.Map<String, Integer> playerTotals,
                              String winner, int citizenVotes, int playerVotes,
                              int abstentions, boolean citizensPrevailed) {}

    public static TallyResult tally(java.util.Map<String, Integer> citizenBlocs,
                                    java.util.Map<String, Integer> playerBallots, int abstentions) {
        java.util.Map<String, Integer> totals = new java.util.TreeMap<>();
        java.util.Map<String, Integer> citizens = new java.util.TreeMap<>();
        java.util.Map<String, Integer> players = new java.util.TreeMap<>();
        int cv = 0, pv = 0;
        if (citizenBlocs != null) for (var e : citizenBlocs.entrySet()) {
            int v = Math.max(0, e.getValue());
            citizens.put(e.getKey(), v); totals.merge(e.getKey(), v, Integer::sum); cv += v;
        }
        if (playerBallots != null) for (var e : playerBallots.entrySet()) {
            int v = Math.max(0, e.getValue());
            players.put(e.getKey(), v); totals.merge(e.getKey(), v, Integer::sum); pv += v;
        }
        String winner = null; int best = -1, bestCitizen = -1;
        for (var e : totals.entrySet()) {
            int c = citizens.getOrDefault(e.getKey(), 0);
            if (e.getValue() > best || (e.getValue() == best && c > bestCitizen)) {
                winner = e.getKey(); best = e.getValue(); bestCitizen = c;
            }
        }
        // Did the citizens' own plurality differ from the players' plurality, and did the citizens' pick win?
        String citizenPick = plurality(citizens), playerPick = plurality(players);
        boolean prevailed = winner != null && citizenPick != null && citizenPick.equals(winner)
                && playerPick != null && !playerPick.equals(winner);
        return new TallyResult(totals, citizens, players, winner, cv, pv, Math.max(0, abstentions), prevailed);
    }

    private static String plurality(java.util.Map<String, Integer> m) {
        String w = null; int best = 0;
        for (var e : m.entrySet()) if (e.getValue() > best) { best = e.getValue(); w = e.getKey(); }
        return w;
    }

    /** Citizen blocs are PERSUADABLE: shares drift slowly under sustained satisfaction / propaganda (§25.10). Returns the new share 0..1. */
    public static double blocDrift(double currentShare, double satisfaction, double propagandaPressure, double dailyRate) {
        double move = (Math.max(-1, Math.min(1, satisfaction)) * 0.5 + Math.max(0, propagandaPressure)) * Math.max(0, dailyRate);
        return Math.max(0, Math.min(1, currentShare + move));
    }

    /** Civil-war split meter 0..1: racial clusters + lord-vs-crown tension + faith split, weighted. */
    public static double splitMeter(double racialClusterFraction, double lordCrownTension, double faithSplitFraction) {
        double m = Math.max(0, Math.min(1, racialClusterFraction)) * 0.4
                + Math.max(0, Math.min(1, lordCrownTension)) * 0.3
                + Math.max(0, Math.min(1, faithSplitFraction)) * 0.3;
        return Math.round(m * 10000.0) / 10000.0;
    }

    /** Government after a successful coup: military coups shift toward Junta within the allowed set; otherwise the government stands. */
    public static String governmentAfterCoup(String governmentId, boolean militaryCoup, boolean shiftAllowed) {
        if (!shiftAllowed || governmentId == null) return governmentId;
        if (militaryCoup) {
            return switch (governmentId.toLowerCase()) {
                case "republic", "collective", "oligarchy", "feudal" -> "junta";
                default -> governmentId;
            };
        }
        return governmentId;
    }

    /** Warband challenge: combat-power roll — the challenger wins on power × roll against the chief. */
    public static boolean challengeSucceeds(double challengerPower, double chiefPower, double roll) {
        double total = Math.max(1, challengerPower) + Math.max(1, chiefPower);
        return roll < Math.max(0.05, Math.min(0.95, challengerPower / total));
    }

    /** Deterministic persona pick from a roll 0..5 (leadership change = persona change). */
    public static Persona personaForRoll(int roll) {
        Persona[] all = Persona.values();
        return all[Math.floorMod(roll, all.length)];
    }

    /** Scheduled leadership interval by government (days); 0 = no scheduled change (event-driven only). */
    public static int scheduledIntervalDays(String governmentId, int republicDays, int collectiveDays, int juntaDays) {
        if (governmentId == null) return 0;
        return switch (governmentId.toLowerCase()) {
            case "republic" -> Math.max(1, republicDays);
            case "collective" -> Math.max(1, collectiveDays);
            case "junta" -> Math.max(1, juntaDays);
            case "anarchist" -> 7; // rotating spokesperson, flavor only
            default -> 0;
        };
    }
}
