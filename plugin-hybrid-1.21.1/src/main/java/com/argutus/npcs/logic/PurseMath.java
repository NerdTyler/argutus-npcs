package com.argutus.npcs.logic;

/**
 * Citizen purse math (SPEC §16): the closed money loop.
 * Wages flow owner → purse (transfer). Citizens spend most of their
 * income back into the local economy the same day. The purse above a
 * floor is taxed weekly, Factions-style. Nothing here creates currency:
 * the only sinks are the burned admin/hire fees and an unspent purse
 * lost on death/quit (both handled outside this class).
 */
public final class PurseMath {
    private PurseMath() {}

    /** Split of a day's spending: food / player goods / services. Percents are config in production use. */
    public record SpendSplit(double food, double goods, double services) {}

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    /** What a citizen spends today: a fraction of today's income, never more than the purse holds. */
    public static double dailySpend(double purseBalance, double incomeToday, double spendFractionOfIncome) {
        if (purseBalance <= 0 || incomeToday <= 0) return 0.0;
        double frac = Math.max(0.0, Math.min(1.0, spendFractionOfIncome));
        return round2(Math.min(purseBalance, incomeToday * frac));
    }

    /** Allocate a spend amount across food / goods / services (percents should sum to 100; remainder lands on food). */
    public static SpendSplit allocate(double amount, double foodPercent, double goodsPercent, double servicesPercent) {
        if (amount <= 0) return new SpendSplit(0, 0, 0);
        double goods = round2(amount * goodsPercent / 100.0);
        double services = round2(amount * servicesPercent / 100.0);
        double food = round2(amount - goods - services);
        return new SpendSplit(food, goods, services);
    }

    /** Weekly purse tax: percent of the balance ABOVE the floor (mirrors Factions' player tax philosophy). */
    public static double weeklyTax(double purseBalance, double floor, double ratePercent, double taxMult) {
        if (purseBalance <= floor) return 0.0;
        return round2((purseBalance - floor) * ratePercent / 100.0 * Math.max(0.0, taxMult));
    }

    /** Share of wages paid that came back as local spending, as a percent. The loop's headline health number. */
    public static double recirculationPercent(double totalSpent, double totalWagesPaid) {
        if (totalWagesPaid <= 0) return 0.0;
        return round2(100.0 * totalSpent / totalWagesPaid);
    }

    /** Purse at end of day: yesterday + income − spend − tax due today. Never negative. */
    public static double endOfDayPurse(double purseBalance, double income, double spend, double taxDue) {
        return round2(Math.max(0.0, purseBalance + income - spend - taxDue));
    }
}
