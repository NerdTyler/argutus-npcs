package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Mercenaries (SPEC §29.8): the rented-sword math. Pure logic, tested.
 *
 * LOCKED INVARIANTS, structural here:
 * - The board's price is the price: {@link #quote} is a pure function of
 *   band + type + term + employer reputation — reproducible by anyone,
 *   no haggling surface exists in the math.
 * - UNPAID = THEY LEAVE: {@link #payrollStep} is the whole default
 *   timeline — PAID stays ACTIVE, one miss is WARNING, a second
 *   consecutive miss is VOID. There is no state in which a band fights
 *   on credit past the second miss.
 * - CONTRACT-LOYAL: {@link #captainEvaluate} refuses a contracted band
 *   any second signature by construction (ALREADY_CONTRACTED).
 * - WAR-HOST MAJORITY: {@link #warHostLegal} requires mercenary
 *   strength STRICTLY below half the host — equality is illegal.
 * - A player is never forced into PvP: nothing in this math moves,
 *   teleports or locks a player; calls only move STANDING numbers.
 *
 * Rank names mirror Factions' MilitaryMath.Rank ladder exactly
 * (RECRUIT..GENERAL) — one ladder for citizens and players alike.
 */
public final class MercenaryMath {
    private MercenaryMath() {}

    public enum Rank {
        RECRUIT, PRIVATE, CORPORAL, SERGEANT, LIEUTENANT, CAPTAIN, COMMANDER, GENERAL;
        public static Rank parse(String s) {
            if (s == null || s.isBlank()) return RECRUIT;
            try { return valueOf(s.trim().toUpperCase()); } catch (IllegalArgumentException e) { return RECRUIT; }
        }
        public boolean officer() { return ordinal() >= CAPTAIN.ordinal(); }
    }

    public enum ContractType {
        GARRISON, FIELD_SERVICE, ESCORT, BODYGUARD;
        public static ContractType parse(String s) {
            if (s == null) return null;
            String n = s.trim().toUpperCase().replace('-', '_').replace(' ', '_');
            if (n.equals("GARRISON_DEFENSE")) n = "GARRISON";
            if (n.equals("CARAVAN_ESCORT") || n.equals("CARAVAN")) n = "ESCORT";
            if (n.equals("PERSONAL_BODYGUARD")) n = "BODYGUARD";
            try { return valueOf(n); } catch (IllegalArgumentException e) { return null; }
        }
        /** Bodyguard contracts sit OUTSIDE war-host math entirely (§29.3 exemption). */
        public boolean warHostExempt() { return this == BODYGUARD; }
    }

    public enum ContractState { ACTIVE, WARNING, VOID, COMPLETED, RELEASED }

    /** One soldier's strength inputs (citizen or player — the math does not care). */
    public record Soldier(String key, Rank rank, int level, int battles, boolean veteran, boolean deserter) {
        public Soldier { if (rank == null) rank = Rank.RECRUIT; }
    }

    /** Tuning bundle for quote/caps — every field is a mercenaries.* config value at the call site. */
    public record Tuning(double baseWagePerSoldierDay, double qualityMultiplierMax, double captainPerRank,
                         double signingFraction, double hirerStrengthFraction, double populationFraction,
                         double populationStrengthPerHead, double serverContractedCap, int bodyguardCap,
                         double retainerFraction, double exhaustionWeight, double employerFloor,
                         double releaseFeeFraction) {}

    // ---------- strength / quality / size ----------

    /** Rank weight on the shared ladder: RECRUIT 1.0 rising 0.2 per step (GENERAL 2.4). */
    public static double rankWeight(Rank r) { return 1.0 + 0.2 * (r == null ? 0 : r.ordinal()); }

    /** One soldier's effective strength: rank weight, battle seasoning (capped), veteran premium, deserter discount. */
    public static double soldierStrength(Soldier s) {
        if (s == null) return 0;
        double v = rankWeight(s.rank());
        v *= 1.0 + 0.03 * Math.min(20, Math.max(0, s.battles()));
        v *= 1.0 + 0.01 * Math.min(10, Math.max(0, s.level()));
        if (s.veteran()) v *= 1.15;
        if (s.deserter()) v *= 0.85; // a band of oath-breakers prices like one (§29.1)
        return Math.round(v * 1000.0) / 1000.0;
    }

    /** §29.8 effectiveStrength — the same weighting the war GUI's expected-defenders math cites. */
    public static double effectiveStrength(List<Soldier> roster) {
        if (roster == null) return 0;
        double sum = 0;
        for (Soldier s : roster) sum += soldierStrength(s);
        return Math.round(sum * 100.0) / 100.0;
    }

    /**
     * Quality 0..100 (derived, never assigned): veteran share (40),
     * average battle seasoning (30), captain record (30), minus the
     * deserter share (up to -20). The captain's record IS a number.
     */
    public static double qualityOf(List<Soldier> roster, Soldier captain) {
        if (roster == null || roster.isEmpty()) return 0;
        int vets = 0, deserters = 0, battles = 0;
        for (Soldier s : roster) { if (s.veteran()) vets++; if (s.deserter()) deserters++; battles += Math.max(0, s.battles()); }
        double vetShare = (double) vets / roster.size();
        double avgBattles = (double) battles / roster.size();
        double captainScore = captain == null ? 0 : Math.min(1.0, soldierStrength(captain) / 3.5);
        double q = vetShare * 40 + Math.min(1.0, avgBattles / 10.0) * 30 + captainScore * 30
                - ((double) deserters / roster.size()) * 20;
        return Math.round(Math.max(0, Math.min(100, q)) * 10.0) / 10.0;
    }

    /** Quality band language the board posts next to the number. */
    public static String qualityBand(double quality) {
        if (quality >= 75) return "ELITE";
        if (quality >= 55) return "VETERAN";
        if (quality >= 35) return "SEASONED";
        if (quality >= 15) return "GREEN";
        return "RAW";
    }

    /** Size band from the exact roster count (config breakpoints; the count itself is always public). */
    public static String sizeBand(int rosterSize, int skirmishMax, int companyMax) {
        if (rosterSize <= Math.max(1, skirmishMax)) return "SKIRMISH";
        if (rosterSize <= Math.max(2, companyMax)) return "COMPANY";
        return "LEGION";
    }

    /** Per-band roster cap for a size band (the §29.10 caps that bind instead of citizens-per-company). */
    public static int rosterCapFor(String sizeBand, int skirmishCap, int companyCap, int legionCap) {
        return switch (sizeBand == null ? "" : sizeBand.toUpperCase()) {
            case "COMPANY" -> Math.max(1, companyCap);
            case "LEGION" -> Math.max(1, legionCap);
            default -> Math.max(1, skirmishCap);
        };
    }

    // ---------- caps (§29.3) ----------

    public record CapResult(boolean legal, double headroom, String binding) {}

    /**
     * §29.8 capFor, composed: hirer fraction of own muster strength,
     * population fraction, and server contracted-strength headroom.
     * Returns the additional mercenary strength the hirer may still
     * sign and WHICH cap binds (named, never silent).
     */
    public static CapResult capFor(double ownMusterStrength, int population, double currentMercStrength,
                                   double serverContractedStrength, Tuning t) {
        if (t == null) return new CapResult(false, 0, "NO_TUNING");
        double byStrength = ownMusterStrength * Math.max(0, t.hirerStrengthFraction()) - Math.max(0, currentMercStrength);
        double byPopulation = Math.max(0, population) * Math.max(0, t.populationFraction())
                * Math.max(0, t.populationStrengthPerHead()) - Math.max(0, currentMercStrength);
        double byServer = Math.max(0, t.serverContractedCap()) - Math.max(0, serverContractedStrength);
        double head = Math.min(byStrength, Math.min(byPopulation, byServer));
        String binding = head == byStrength ? "HIRER_FRACTION" : head == byPopulation ? "POPULATION_FRACTION" : "SERVER_CAP";
        return new CapResult(head > 0, Math.round(head * 100.0) / 100.0, binding);
    }

    /** WAR-HOST MAJORITY: mercenary strength must remain STRICTLY below 50% of the host total. */
    public static boolean warHostLegal(double mercenaryStrength, double ownStrength) {
        double total = Math.max(0, mercenaryStrength) + Math.max(0, ownStrength);
        return total > 0 && mercenaryStrength < total * 0.5;
    }

    // ---------- quote (§29.2 / §29.8) ----------

    public record Quote(double signing, double dailyWage, double termTotal, double perSoldierDay, double signingFractionUsed) {}

    /** Employer-reputation signing adjustment: honest hirers pay the base fraction; defaulters pay more skin. */
    public static double signingFractionFor(double baseFraction, double employerReputation) {
        double base = Math.max(0, Math.min(1, baseFraction));
        if (employerReputation >= 50) return base;
        return Math.min(1.0, base + (50 - Math.max(0, employerReputation)) * 0.01);
    }

    /**
     * §29.8 quote — the board's number. Per-soldier day rate = base wage
     * x rank weight x quality multiplier x captain premium; the bodyguard
     * detachment is capped to its own tiny cap (§29.3). Signing = the
     * reputation-adjusted fraction of the term's wages.
     */
    public static Quote quote(List<Soldier> roster, Soldier captain, ContractType type, int termDays,
                              double employerReputation, Tuning t) {
        if (t == null || roster == null || roster.isEmpty() || termDays <= 0) return new Quote(0, 0, 0, 0, 0);
        List<Soldier> billed = roster;
        if (type == ContractType.BODYGUARD && roster.size() > Math.max(1, t.bodyguardCap()))
            billed = roster.subList(0, Math.max(1, t.bodyguardCap()));
        double quality = qualityOf(roster, captain);
        double qualityMult = 1.0 + (quality / 100.0) * Math.max(0, t.qualityMultiplierMax());
        double captainMult = 1.0 + (captain == null ? 0 : captain.rank().ordinal()) * Math.max(0, t.captainPerRank());
        double daily = 0;
        for (Soldier s : billed) daily += t.baseWagePerSoldierDay() * rankWeight(s.rank());
        daily = daily * qualityMult * captainMult;
        double perSoldier = billed.isEmpty() ? 0 : daily / billed.size();
        double fraction = signingFractionFor(t.signingFraction(), employerReputation);
        double signing = daily * termDays * fraction;
        return new Quote(round2(signing), round2(daily), round2(signing + daily * termDays),
                round2(perSoldier), Math.round(fraction * 1000.0) / 1000.0);
    }

    // ---------- payroll state machine (§29.2 / §29.8) ----------

    public record PayrollResult(ContractState next, int missedDays, double debtAccrued) {}

    /**
     * §29.8 payrollStep — the default timeline as a pure state machine.
     * PAID clears the miss count; a miss from ACTIVE warns; a miss from
     * WARNING voids and the missed days' wages accrue as ledger debt.
     * Terminal states (VOID/COMPLETED/RELEASED) never move.
     */
    public static PayrollResult payrollStep(ContractState state, boolean paid, int missedDays, double dailyWage) {
        if (state == null) state = ContractState.ACTIVE;
        if (state == ContractState.VOID || state == ContractState.COMPLETED || state == ContractState.RELEASED)
            return new PayrollResult(state, missedDays, 0);
        if (paid) return new PayrollResult(ContractState.ACTIVE, 0, 0);
        int missed = Math.max(0, missedDays) + 1;
        if (state == ContractState.WARNING || missed >= 2)
            return new PayrollResult(ContractState.VOID, missed, round2(Math.max(0, dailyWage) * missed));
        return new PayrollResult(ContractState.WARNING, missed, 0);
    }

    /** Early-release fee: the release fraction of the wages remaining in the term (§29.4). */
    public static double releaseFee(double dailyWage, int daysRemaining, Tuning t) {
        if (t == null) return 0;
        return round2(Math.max(0, dailyWage) * Math.max(0, daysRemaining) * Math.max(0, t.releaseFeeFraction()));
    }

    // ---------- exhaustion (§29.7 / §29.8) ----------

    /**
     * §29.8 exhaustionWeight — ONE function, Crown cites it. Citizen
     * classes at the §C3-aligned table (soldier 1.0, civilian 1.5,
     * leader 3.0); MERCENARY classes at the config weight (default
     * 0.25) of the matching citizen class. Rented blood costs money,
     * not exhaustion — priced honestly in wages instead.
     */
    public static double exhaustionWeight(String casualtyClass, double mercenaryWeight) {
        if (casualtyClass == null) return 0;
        double w = Math.max(0, Math.min(1, mercenaryWeight));
        return switch (casualtyClass.trim().toUpperCase()) {
            case "SOLDIER", "CITIZEN_SOLDIER" -> 1.0;
            case "CIVILIAN" -> 1.5;
            case "LEADER", "CAPTAIN" -> 3.0;
            case "MERCENARY", "MERCENARY_SOLDIER" -> w * 1.0;
            case "MERCENARY_CAPTAIN" -> w * 3.0;
            default -> 0.0;
        };
    }

    // ---------- reputation (§29.1 / §29.8) ----------

    /** Band reputation score from its public ledger: honored contracts and battles up, defaults suffered down. */
    public static double reputationScore(int taken, int honored, int battles, int casualties, int defaultsSuffered) {
        double s = honored * 10.0 + battles * 4.0 + Math.min(20, taken) - casualties * 0.5 - defaultsSuffered * 2.0;
        return Math.round(Math.max(0, s) * 10.0) / 10.0;
    }

    /**
     * §29.8 epithetFor — earned from the record, never assigned. Checked
     * in order; the first threshold crossed names the band.
     */
    public static String epithetFor(int honored, int battles, int casualties, int defaultsSuffered) {
        if (battles >= 3 && casualties == 0) return "the Unbroken";
        if (defaultsSuffered >= 2 && honored >= 3) return "the Twice-Stiffed, Still Standing";
        if (honored >= 8) return "the Twice-Paid";
        if (battles >= 6) return "the Bloodied";
        if (honored >= 4) return "the Proven";
        return "";
    }

    public enum EmployerEvent { CONTRACT_HONORED, CONTRACT_RELEASED_PAID, DEFAULT, VOIDED_ON_HIRER, BRIBE_ATTEMPT }

    /** §29.8 reputationStep (employer side): mechanical reputation, 0..100, starts neutral. */
    public static double employerReputationStep(double current, EmployerEvent event) {
        if (event == null) return clampRep(current);
        double d = switch (event) {
            case CONTRACT_HONORED -> 5;
            case CONTRACT_RELEASED_PAID -> 2;
            case DEFAULT, VOIDED_ON_HIRER -> -25;
            case BRIBE_ATTEMPT -> -5;
        };
        return clampRep(current + d);
    }

    /** Below the floor, bands REFUSE the signature outright — with the reason shown (§29.2). */
    public static boolean employerRefused(double employerReputation, Tuning t) {
        return t != null && employerReputation < t.employerFloor();
    }

    /**
     * Captain evaluation of a legal offer (§29.4): returns null when the
     * captain signs, else the REFUSAL REASON (shown, never silent).
     * Player-captain bands skip this — the captain decides personally
     * and this math is shown to them as ADVICE only.
     */
    public static String captainEvaluate(boolean bandContracted, double employerReputation, Tuning t,
                                         ContractType type, double bandStrength, double enemyStrength,
                                         boolean hirerCanLegallyFight) {
        if (bandContracted) return "ALREADY_CONTRACTED: the band is contract-loyal and cannot be hired away mid-term.";
        if (t != null && employerRefused(employerReputation, t))
            return "EMPLOYER_DEFAULTS: employer reputation " + (long) employerReputation
                    + " is below the refusal floor " + (long) t.employerFloor() + " — bands do not sign for stiffs.";
        if (!hirerCanLegallyFight)
            return "ILLEGAL_WAR: a band may only fight wars the hirer could legally fight — this hirer cannot.";
        if (type == ContractType.FIELD_SERVICE && enemyStrength > 0 && bandStrength > 0
                && enemyStrength > bandStrength * 2.5)
            return "SUICIDAL_POSTING: the enemy outmatches the band more than two-to-one — the captain declines.";
        return null;
    }

    // ---------- member standing (§29.6 / §29.8) ----------

    public enum MemberEvent { CALL_ANSWERED, CALL_MISSED, BATTLE_PRESENT, CONTRACT_COMPLETED, CAPTAIN_RELEASE, DESERTION, DISCHARGE }

    /** §29.8 standingStep — standing 0..100; desertion zeroes it with THIS band; discharge is a record, applied by the caller. */
    public static double standingStep(double standing, MemberEvent event, double callSkipCost) {
        if (event == null) return clampStanding(standing);
        return switch (event) {
            case CALL_ANSWERED -> clampStanding(standing + 5);
            case CALL_MISSED -> clampStanding(standing - Math.max(0, callSkipCost));
            case BATTLE_PRESENT -> clampStanding(standing + 3);
            case CONTRACT_COMPLETED -> clampStanding(standing + 10);
            case CAPTAIN_RELEASE -> clampStanding(standing);
            case DESERTION -> 0;
            case DISCHARGE -> clampStanding(standing);
        };
    }

    /** A pattern of skipped calls is a discharge (config threshold of missed calls). */
    public static boolean dischargeDue(int missedCalls, int threshold) {
        return missedCalls >= Math.max(1, threshold);
    }

    /** A member's daily wage share from the band purse: per-soldier rate scaled by standing and band rank. */
    public static double memberWageShare(double perSoldierDay, double standing, Rank rank) {
        double standingFactor = 0.5 + Math.max(0, Math.min(100, standing)) / 200.0; // 0.5x at 0 standing, 1.0x at 100
        return round2(Math.max(0, perSoldierDay) * standingFactor * (1.0 + 0.1 * (rank == null ? 0 : rank.ordinal())));
    }

    /** A desertion/breach record prices a new member's start: standing starts docked, never barred (§29.6). */
    public static double startingStanding(int breachRecords) {
        return Math.max(0, 50 - 15.0 * Math.max(0, breachRecords));
    }

    // ---------- succession & viability (§29.8) ----------

    /** One succession candidate — player and citizen in ONE list, no thumb on the scale. */
    public record Candidate(String key, boolean player, double standing, double contribution,
                            int battles, int contractsCompleted, long seniorityDay) {}

    /** §29.8 captainSuccessor — the vacancy offer order: contribution, then standing, then seniority. */
    public static List<String> captainSuccessor(List<Candidate> candidates) {
        List<Candidate> sorted = new ArrayList<>();
        if (candidates != null) for (Candidate c : candidates) if (c != null && c.key() != null && !c.key().isBlank()) sorted.add(c);
        sorted.sort(Comparator.comparingDouble(Candidate::contribution).reversed()
                .thenComparing(Comparator.comparingDouble(Candidate::standing).reversed())
                .thenComparingLong(Candidate::seniorityDay));
        List<String> out = new ArrayList<>();
        for (Candidate c : sorted) out.add(c.key());
        return out;
    }

    public record Viability(boolean viable, String reason) {}

    /** §29.8 bandViability — dissolution check: roster floor, or captain vacancy with no successor. */
    public static Viability bandViability(int rosterSize, boolean captainAlive, boolean successorExists, int rosterFloor) {
        if (rosterSize < Math.max(1, rosterFloor))
            return new Viability(false, "ROSTER_FLOOR: " + rosterSize + " soldiers is below the viability floor " + Math.max(1, rosterFloor) + ".");
        if (!captainAlive && !successorExists)
            return new Viability(false, "NO_CAPTAIN: the captain is gone and no successor stands in the record.");
        return new Viability(true, "");
    }

    // ---------- founding / deposition / travel ----------

    /** A charter below the founding floor never activates (§29.10). */
    public static boolean charterActivates(int citizenRoster, int minFoundingRoster) {
        return citizenRoster >= Math.max(0, minFoundingRoster);
    }

    /** Deposition: a majority of ALL officers deposes (§29.10) — abstentions count against. */
    public static boolean depositionPasses(int votesFor, int officersTotal) {
        return officersTotal > 0 && votesFor * 2 > officersTotal;
    }

    /** Party travel on the transport abstraction: days by route distance, never teleportation. */
    public static int travelDays(double distanceBlocks, double blocksPerDay) {
        if (distanceBlocks <= 0) return 0;
        return Math.max(1, (int) Math.ceil(distanceBlocks / Math.max(1, blocksPerDay)));
    }

    /** Chronicle gate: contracts at/above the config value threshold enter the Annals (§29.7). */
    public static boolean chronicleWorthy(double contractValue, double threshold) {
        return contractValue >= Math.max(0, threshold) && contractValue > 0;
    }

    // ---------- band names (generated; the captain's record may rename, never a hirer) ----------

    private static final String[] NAME_A = {"Iron", "Red", "Black", "Golden", "Free", "Ashen", "Scarlet", "Silent", "Broken", "Howling"};
    private static final String[] NAME_B = {"Company", "Spears", "Blades", "Wolves", "Standard", "Lances", "Crows", "Hounds", "Swords", "Banners"};

    public static String bandNameFor(long seed) {
        long s = Math.abs(seed * 31 + 7);
        return "The " + NAME_A[(int) (s % NAME_A.length)] + " " + NAME_B[(int) ((s / NAME_A.length) % NAME_B.length)];
    }

    private static double clampRep(double v) { return Math.round(Math.max(0, Math.min(100, v)) * 10.0) / 10.0; }
    private static double clampStanding(double v) { return Math.round(Math.max(0, Math.min(100, v)) * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
