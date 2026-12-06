package com.argutus.npcs.logic;

import java.util.Locale;

/**
 * Labour-union arithmetic (SPEC §57, NPCs 1.5.18) — formation
 * verdicts under each government's labour law, dues/premium
 * splits, the arrears→strike counter, strike stipends, and the
 * contentment track that feeds the §56 production multiplier.
 *
 * NOT logic/UnionMath — that class is §28.13 PERSONAL (dynastic)
 * unions for ArgutusCrown and is untouched. The labour classes
 * carry the Labor- prefix everywhere for exactly that reason.
 *
 * Tyler's order (2026-11-29 12:38): "Allow unions to form if gov
 * type allows". The matrix below is the law: which governments
 * let a local exist at all, and what the local can do. Premiums
 * and dues are splits and additions defined by §57 — base wage
 * amounts are never retuned here.
 *
 * Bukkit-free: money is doubles, governments are lowercase ids.
 */
public final class LaborUnionMath {
    private LaborUnionMath() {}

    /** The labour regimes a government can impose. */
    public enum Mode {
        /** Independent local, full premium, strike allowed (republic, anarchist). */
        FULL,
        /** State union: premium split half wages / half town pool, NO strike — grievances become Director priority wage orders (collective). */
        STATE,
        /** Productivity council: premium floats with the industry's profitable days, strike allowed (technocracy). */
        COUNCIL,
        /** Guild: premium, NO strike — arrears flag the employer for Director-priority payment; a faith tithe feeds the fund (theocracy). */
        GUILD,
        /** Chartered local: premium, strike allowed; feudal charters additionally cost a fee + a higher worker floor (monarchy, feudal). */
        CHARTERED,
        /** Weak local: small premium, strike allowed (oligarchy). */
        WEAK,
        /** No independent local ever: a standing wage floor (base × 1.10) instead — no org, no fund, no strike (fascist). */
        SYNDICATE,
        /** Formation refused and logged SUPPRESSED (junta). */
        BANNED,
        /** Nothing forms, nothing is organised (warband; also the unknown-government fallback). */
        NONE
    }

    /**
     * One government's labour law.
     *
     * @param mode       the regime
     * @param premiumPct the daily wage premium, % of base wage (COUNCIL computes its own — see councilPremiumPct)
     */
    public record Policy(Mode mode, int premiumPct) {}

    /** Unknown governments: no labour law, no locals. */
    public static final Policy FALLBACK = new Policy(Mode.NONE, 0);

    /** Tyler's union matrix (2026-11-29) — the config defaults (director.union-policy.&lt;gov&gt;.mode|premium-pct); this table is the fallback, not a second law. */
    public static Policy defaultPolicy(String governmentId) {
        if (governmentId == null) return FALLBACK;
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "republic" -> new Policy(Mode.FULL, 25);
            case "anarchist" -> new Policy(Mode.FULL, 35);
            case "collective" -> new Policy(Mode.STATE, 15);
            case "technocracy" -> new Policy(Mode.COUNCIL, 0);
            case "theocracy" -> new Policy(Mode.GUILD, 15);
            case "monarchy" -> new Policy(Mode.CHARTERED, 20);
            case "feudal" -> new Policy(Mode.CHARTERED, 20);
            case "oligarchy" -> new Policy(Mode.WEAK, 10);
            case "fascist" -> new Policy(Mode.SYNDICATE, 0);
            case "junta" -> new Policy(Mode.BANNED, 0);
            case "warband" -> new Policy(Mode.NONE, 0);
            default -> FALLBACK;
        };
    }

    /** A local may exist at all under this law (SYNDICATE organises by decree instead; BANNED/NONE never). */
    public static boolean formationAllowed(Policy p) {
        return switch (p.mode()) {
            case FULL, STATE, COUNCIL, GUILD, CHARTERED, WEAK -> true;
            case SYNDICATE, BANNED, NONE -> false;
        };
    }

    /** Strikes are a weapon of independent and chartered locals — state unions and guilds route grievances instead. */
    public static boolean canStrike(Policy p) {
        return switch (p.mode()) {
            case FULL, COUNCIL, CHARTERED, WEAK -> true;
            case STATE, GUILD, SYNDICATE, BANNED, NONE -> false;
        };
    }

    /** The fascist syndicate's standing wage floor: staffed industry wages pay base × this, by law, with no local at all. */
    public static final double SYNDICATE_WAGE_MULT = 1.10;

    // ------------------------------------------------------------ formation

    /**
     * The dissatisfaction trigger: any wage arrears in the last
     * cycle, OR the average member purse below the threshold, OR
     * the seeded chance roll landing (merely-eligible locals still
     * organise sometimes — that is what the chance is for).
     */
    public static boolean formationTriggered(boolean anyArrearsLastCycle, double averagePurse,
                                             double purseThreshold, double roll, double formChance) {
        if (anyArrearsLastCycle) return true;
        if (averagePurse < purseThreshold) return true;
        return roll < formChance;
    }

    /** Deterministic [0,1) roll from a string key — the same recipe as PropertyMath.seededRoll (§52's daily rolls). */
    public static double seededRoll(String key) {
        return ((key == null ? 0 : key.hashCode()) & 0x7fffffff) % 10_000 / 10_000.0;
    }

    /**
     * The feudal charter: a one-time fee split across the founding
     * members PRO-RATA to their purses. Affordable only when the
     * purses together cover the fee; charges conserve the fee
     * exactly (the last member absorbs rounding).
     */
    public record CharterSplit(boolean affordable, double[] charges) {}

    public static CharterSplit charterCharges(double[] purses, double fee) {
        double total = 0;
        for (double p : purses) total += Math.max(0, p);
        if (fee <= 0) return new CharterSplit(true, new double[purses.length]);
        if (total < fee) return new CharterSplit(false, new double[purses.length]);
        double[] out = new double[purses.length];
        double assigned = 0;
        for (int i = 0; i < purses.length; i++) {
            if (i == purses.length - 1) { out[i] = round2(fee - assigned); break; }
            out[i] = round2(fee * Math.max(0, purses[i]) / total);
            assigned += out[i];
        }
        return new CharterSplit(true, out);
    }

    // ------------------------------------------------------------ money splits

    /** Dues: this % of a member's daily wage routes to the local's fund instead of their purse (a split, not a raise). */
    public static double duesOf(double wage, int duesPct) {
        return round2(Math.max(0, wage) * Math.max(0, duesPct) / 100.0);
    }

    /** The daily premium owed on one member's wage at a fixed premium %. */
    public static double premiumOf(double wage, int premiumPct) {
        return round2(Math.max(0, wage) * Math.max(0, premiumPct) / 100.0);
    }

    /** Technocracy council premium %: 10 + 20 × (profitable days in the last 7 / 7), integer-rounded. */
    public static int councilPremiumPct(double profitableFraction) {
        double frac = Math.max(0, Math.min(1, profitableFraction));
        return (int) Math.round(10 + 20 * frac);
    }

    /** The premium % a policy charges today (COUNCIL floats with profitability; everyone else is fixed). */
    public static int premiumPctFor(Policy p, double profitableFraction) {
        return p.mode() == Mode.COUNCIL ? councilPremiumPct(profitableFraction) : Math.max(0, p.premiumPct());
    }

    /** Collective STATE split of one premium payment: half to the member's wages, half to the town pool. Conserves exactly. */
    public record Split(double toWages, double toPool) {}

    public static Split collectiveSplit(double premium) {
        double wages = round2(Math.max(0, premium) / 2);
        return new Split(wages, round2(Math.max(0, premium) - wages));
    }

    // ------------------------------------------------------------ strike & contentment tracks

    /** The consecutive-arrears counter after one cycle: a fully-paid premium resets it, a missed one increments it. */
    public static int nextArrearsDays(int current, boolean premiumPaidToday) {
        return premiumPaidToday ? 0 : Math.max(0, current) + 1;
    }

    /** Strike is due at this many CONSECUTIVE arrears days — and only where the law allows striking at all. */
    public static boolean strikeDue(int arrearsDays, int strikeDays, Policy p) {
        return canStrike(p) && strikeDays > 0 && arrearsDays >= strikeDays;
    }

    /** The strike stipend: half a member's base wage per strike day, drawn from the fund while it lasts. */
    public static double stipendOf(double baseWage) {
        return round2(Math.max(0, baseWage) * 0.5);
    }

    /** The contentment counter after one cycle: a non-strike day with the premium fully paid increments it; anything else resets it. */
    public static int nextContentDays(int current, boolean premiumFullyPaid, boolean striking) {
        return (!striking && premiumFullyPaid) ? Math.max(0, current) + 1 : 0;
    }

    /** Contented at this many consecutive settled days: the industry earns its production bonus. */
    public static final int CONTENT_DAYS = 7;

    public static boolean contented(int contentDays) {
        return contentDays >= CONTENT_DAYS;
    }

    /** The §56 production multiplier a local's state imposes: strike halts output entirely; contentment adds a tenth. */
    public static double productionMultiplier(boolean striking, int contentDays) {
        if (striking) return 0;
        return contented(contentDays) ? 1.1 : 1.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
