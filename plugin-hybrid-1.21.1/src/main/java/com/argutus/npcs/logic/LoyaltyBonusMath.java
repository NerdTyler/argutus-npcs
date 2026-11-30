package com.argutus.npcs.logic;

import java.util.Locale;

/**
 * Loyalty bonus policy (SPEC §72.6–§72.8, NPCs 1.5.34) — the
 * pure math behind the weekly thanks. Form: a weekly percentage
 * of a contributor's UNBONUSED credited value, paid in coin
 * from the faction treasury through the shipped offline-deposit
 * seam. The RATE is FLAT 10% on every row but the Theocracy's
 * split (Tyler's settled Q2) — the bend lives in eligibility,
 * destination and framing, because the rate is a §65 number
 * and eleven rates would make the sustainability math
 * eleven-headed. Posture reads the RECEIVING faction's
 * government (the town being stocked is the town that thanks).
 *
 * Three hard caps (§72.8), all enforced with this math and the
 * manager's shipped §65 reads: proportionality (a bonus is at
 * most the rate × value actually received and still un-thanked),
 * the weekly pool cap (10% of treasury − reserve floor; if the
 * computed bonuses exceed the pool, ALL defer — no pro-rata
 * dribble), and the runway suspension (no beat runs while
 * SustainabilityMath runway is under the §65.5 threshold of 30
 * days, and no payment may breach the reserve floor). No locked
 * §65 number moves.
 *
 * Companies are NEVER bonused (§71's wall: a §71 gift "comes
 * back never, in any event") — this math's population is
 * §72's player contributors only, by construction.
 */
public final class LoyaltyBonusMath {
    private LoyaltyBonusMath() {}

    /** Tyler's settled Q2: the flat bonus rate, percent of unbonused value. */
    public static final double BASE_RATE_PCT = 10;
    /** Gratitude is not paid in dust: a contributor's unbonused value must reach this before a beat pays them. */
    public static final double MIN_UNBONUSED = 50;
    /** §72.8 cap 2: the weekly pool is at most this % of (treasury − reserve floor). */
    public static final double DEFAULT_POOL_CAP_PCT = 10;

    public enum Eligibility { EVERYONE, MEMBERS_ONLY, NONE }
    public enum Destination { COIN, POOL, NONE }

    /**
     * One government's loyalty law.
     *
     * @param ratePct       % of unbonused value paid weekly (flat 10 — settled Q2)
     * @param adherentSplit the Theocracy bend: state-faith adherents at the full rate, others at half
     * @param framing       the payment's name in the receiving government's voice (activity book + receiver line)
     */
    public record Policy(double ratePct, Eligibility eligibility, Destination destination,
                         boolean adherentSplit, String framing) {}

    /** Unknown governments: everyone thanked in coin at the flat rate — the open row. */
    public static final Policy FALLBACK = new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "the town's thanks");

    /** Tyler's §72.7 table (settled Q1–Q3, 2026-11-30), keyed by lowercase government id. */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "republic" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "the public register records the town's thanks");
            case "fascist" -> new Policy(BASE_RATE_PCT, Eligibility.MEMBERS_ONLY, Destination.COIN, false, "the State's gratitude");
            case "monarchy" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "a royal bounty");
            case "theocracy" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, true, "alms-return");
            case "collective" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.POOL, false, "the commons thanks the commons");
            case "oligarchy" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "the ranked ledger records the town's thanks");
            case "anarchist" -> new Policy(0, Eligibility.NONE, Destination.NONE, false, "mutual aid is its own reward");
            case "warband" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "the band returns gift for gift");
            case "junta" -> new Policy(BASE_RATE_PCT, Eligibility.MEMBERS_ONLY, Destination.COIN, false, "the council's gratitude");
            case "feudal" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "the liege's generosity");
            case "technocracy" -> new Policy(BASE_RATE_PCT, Eligibility.EVERYONE, Destination.COIN, false, "formula payment");
            default -> FALLBACK;
        };
    }

    /** The Anarchist exception is total: no contributor standing is kept, so no bonus beat runs (§72.7/§72.9). */
    public static boolean keepsStanding(Policy p) {
        return p != null && p.destination() != Destination.NONE && p.eligibility() != Eligibility.NONE;
    }

    /** Bonuses are judged weekly: at the daily beat when dayIndex % 7 == 0 (§71's cadence). */
    public static boolean bonusWeek(long dayIndex) {
        return dayIndex >= 0 && dayIndex % 7 == 0;
    }

    /** Whether this contributor may be thanked under the row (members-only rows refuse foreigners — their gift still books). */
    public static boolean eligible(Policy p, boolean factionMember) {
        if (p == null) return false;
        return switch (p.eligibility()) {
            case EVERYONE -> true;
            case MEMBERS_ONLY -> factionMember;
            case NONE -> false;
        };
    }

    /** The rate one contributor is thanked at: the adherent split halves the rate for non-adherents (10 → 5). */
    public static double effectiveRatePct(Policy p, boolean stateFaithAdherent) {
        if (p == null) return 0;
        if (p.adherentSplit() && !stateFaithAdherent) return p.ratePct() / 2.0;
        return p.ratePct();
    }

    /** One contributor's bonus for this beat: rate × unbonused, 0 below the dust minimum. Rounded to cents. */
    public static double bonusFor(double unbonused, Policy p, boolean stateFaithAdherent) {
        if (p == null || unbonused < MIN_UNBONUSED) return 0;
        double due = unbonused * effectiveRatePct(p, stateFaithAdherent) / 100.0;
        return Math.round(due * 100.0) / 100.0;
    }

    /** §72.8 cap 2: the week's pool — pct of the treasury's headroom above the reserve floor, never negative. */
    public static double poolCap(double treasury, double reserveFloor, double capPct) {
        return Math.max(0, treasury - reserveFloor) * Math.max(0, capPct) / 100.0;
    }

    /** If the computed bonuses exceed the pool, ALL defer whole — no pro-rata dribble (§72.6/§72.8). */
    public static boolean paysWhole(double totalDue, double poolCap) {
        return totalDue > 0 && totalDue <= poolCap + 1e-9;
    }

    /** §72.8 cap 3 (the §65.5 runway rule): a short runway suspends the beat entirely. A threshold of 0 disables the gate. */
    public static boolean suspended(int runwayDays, int thresholdDays) {
        return thresholdDays > 0 && runwayDays < thresholdDays;
    }

    /** No payment may take the treasury to or below the reserve floor (§72.8 cap 3, second half). */
    public static boolean breachesFloor(double treasury, double totalDue, double reserveFloor) {
        return treasury - totalDue <= reserveFloor;
    }

    /** The verdict of settling the Collective POOL payment: whether it paid, and both balances after it. */
    public record PoolSettlement(boolean paid, double treasuryAfter, double poolAfter) {}

    /**
     * §72.6 (audit fix, 1.5.34 wave): the Collective row's bonus is
     * paid FROM the faction treasury into the capital town's §52
     * pool — the treasury is debited exactly what the pool is
     * credited, in one withdraw of the whole total the pre-checks
     * above (paysWhole / breachesFloor) already judged. The
     * settlement is all-or-nothing, exactly like the coin branch
     * beside it: when the withdraw fails, NOTHING moves — no pool
     * credit, and the caller zeroes no contributor's unbonused
     * accumulator, so the whole beat retries next week with the
     * debt of gratitude intact. (Before the fix the POOL branch
     * credited the pool with no treasury debit anywhere — the
     * bonus was minted.)
     */
    public static PoolSettlement settlePool(double treasury, double poolBalance, double totalDue, boolean withdrawSucceeded) {
        if (totalDue <= 0 || !withdrawSucceeded) return new PoolSettlement(false, treasury, poolBalance);
        return new PoolSettlement(true, treasury - totalDue, poolBalance + totalDue);
    }
}
