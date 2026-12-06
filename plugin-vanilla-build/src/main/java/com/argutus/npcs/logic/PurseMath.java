package com.argutus.npcs.logic;

/**
 * Citizen purse math (SPEC §16): the closed money loop.
 * Wages flow owner → purse (transfer). Citizens spend most of their
 * income back into the local economy the same day, and EVERY share of
 * that spend is credited somewhere (audit A-4, fixed 1.3.2):
 *   services (25%) → the owner (desk fees at the owner's services);
 *   food     (40%) → the owner's food-storage operator/treasury (the
 *                    storage the citizen's §4.3 food is drawn from);
 *   goods    (35%) → the citizen's faction treasury as market
 *                    purchases (player-listed goods settle through the
 *                    faction market); with no faction market in reach
 *                    the goods share falls back to the owner.
 * Nothing here creates currency. The loop's TRUE sinks are the burned
 * admin fee (1/citizen/day) and hire fees, plus the funeral cost on
 * death — all handled outside this class. The weekly purse tax is a
 * transfer to the faction treasury, not a sink. An unspent purse that
 * leaves with a quitting citizen exits circulation uncredited.
 */
public final class PurseMath {
    private PurseMath() {}

    /** Split of a day's spending: food / player goods / services. Percents are config in production use. */
    public record SpendSplit(double food, double goods, double services) {}

    /**
     * Where a day's spend lands (audit A-4 routing): services to the
     * owner, food to the food-storage operator, goods to the faction
     * treasury's market — or to the owner when no faction market
     * exists for this citizen. The four channels always sum to the
     * spend total: circulation, never deletion.
     */
    public record SpendRoute(double servicesToOwner, double foodToFoodStore,
                             double goodsToFactionTreasury, double goodsToOwnerFallback) {
        public double total() { return round2(servicesToOwner + foodToFoodStore + goodsToFactionTreasury + goodsToOwnerFallback); }
        /** Everything that lands on the owner-side rails (services + food store + fallback goods). */
        public double toOwnerRails() { return round2(servicesToOwner + foodToFoodStore + goodsToOwnerFallback); }
    }

    /** Route a spend split to its destinations. {@code factionMarket} = the citizen has a faction context whose treasury runs the local market. */
    public static SpendRoute route(SpendSplit split, boolean factionMarket) {
        if (split == null) return new SpendRoute(0, 0, 0, 0);
        return new SpendRoute(split.services(), split.food(),
                factionMarket ? split.goods() : 0.0,
                factionMarket ? 0.0 : split.goods());
    }

    /**
     * Conservation check for one paid+fed citizen day (audit A-4 test
     * form): the owner's total outflow (wage + the burned admin fee)
     * must equal what the citizen retains from the wage, plus every
     * routed spend credit, plus the named sink (the admin fee itself).
     * Holds to the cent.
     */
    public static boolean dayConserves(double wagePaid, double adminFeeSink, double citizenRetention, SpendRoute route) {
        if (route == null) return false;
        double in = round2(wagePaid + adminFeeSink);
        double out = round2(citizenRetention + route.total() + adminFeeSink);
        return Math.abs(in - out) < 0.005;
    }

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
