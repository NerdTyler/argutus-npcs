package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * City sustainability arithmetic (SPEC §65, NPCs 1.5.23) — the
 * pure math behind Tyler's order (2026-11-29 15:19 EST: "just
 * make it sustainable actually", raised at 15:20: "make the
 * cities sustainable so they can exist over time").
 *
 * THE AUDIT THIS CLASS ENCODES (§65.1): the shipped §16 loop
 * already returns a faction citizen's full daily spend (80% of
 * the wage, config purse.spend-fraction-of-income) to the faction
 * treasury the same day — services and food shares ride the owner
 * rails, the goods share lands in the treasury as market
 * purchases (PurseMath.route, audit A-4). So the wage is NOT a
 * 25/day leak: the loop's true per-citizen cost is the retained
 * 20% plus the burned admin fee. The structural drain the 15:07
 * projection saw is what remains AFTER that recovery: purse
 * retention, the admin sink, claim upkeep (ArgutusFactions,
 * external to this plugin), and industry income too thin to
 * cover them (8 units/worker/day at ~0.55 ≈ 4.4/day). §65 closes
 * the gap on the production side, per Tyler's lever order —
 * output value, sell-through, the recovery rails as shipped,
 * tourism at §63 rates — and never touches the 25/day wage.
 *
 * CONSERVATION LAW: every IN line of {@link Ledger} traces to a
 * named rail (spend-back ≤ wages paid; industry sales ≤ goods
 * produced × price, cap-limited by the §56.3 guardrails; rent
 * from tenant purses; tourism from visitor purses). Nothing in
 * this class mints money; the tests assert the traces.
 *
 * Bukkit-free: counts are ints, money is doubles, prices and
 * market quantities are caller-supplied.
 */
public final class SustainabilityMath {
    private SustainabilityMath() {}

    // ------------------------------------------------------------ per-government production character

    /**
     * §65's per-government production multiplier, applied to
     * industry output alongside the §57 union multiplier. Mapped
     * onto the character the shipped tables already give each
     * government: fascist production discipline and technocracy
     * efficiency produce more per worker; a junta's drilled labor
     * a little more; the collective's equalized pace and the
     * warband's raider economy a little less. Everyone else works
     * the standard day. This is a §65-native dial — it changes no
     * shipped §56/§57 number.
     */
    public static double govOutputMult(String governmentId) {
        if (governmentId == null) return 1.0;
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "fascist" -> 1.10;      // production discipline (mirrors the §57 syndicate floor's character)
            case "technocracy" -> 1.10;  // certified efficiency (mirrors its council/xp character)
            case "junta" -> 1.05;        // drilled labor (mirrors its boosted-guard character)
            case "collective" -> 0.95;   // equalized pace — its road is the low burn, not volume
            case "warband" -> 0.90;      // raiders, not farmers — its road is minimal overhead
            default -> 1.0;
        };
    }

    /** The road each government walks to break-even (SPEC §65.6) — documentation in code, asserted complete by tests. */
    public static String roadOf(String governmentId) {
        if (governmentId == null) return "the standard road: production, rents and the spend loop";
        return switch (governmentId.toLowerCase(Locale.ROOT)) {
            case "fascist" -> "production discipline: output ×1.10 and a 70% market floor — volume sold carefully";
            case "collective" -> "the low burn: equalized wages, communal feeding (food ×0.90), socialized rent to the pool";
            case "technocracy" -> "efficiency: output ×1.10, elasticity-dynamic market caps, formula rents";
            case "oligarchy" -> "trade margins: the widest sell-through (12% cap), free rents to 10, landlord tax skim";
            case "republic" -> "rents and visitors: free rents to 10, an 8% market cap, tourism draws";
            case "monarchy" -> "tenant dues: capped rents plus a 25% skim of player landlords' receipts";
            case "feudal" -> "tenant dues and a light table: monarchy's skim with food ×0.95";
            case "theocracy" -> "pilgrims: temple tourism and visitor spend, food ×0.90, guild stability (no strikes)";
            case "junta" -> "command economy: requisition at 0% compensation cuts the food/material bill, unions banned";
            case "warband" -> "minimal overhead: cheap hires, no purse tax, burst selling — a lean camp, not a fat city";
            case "anarchist" -> "no treasury to drain: faction-owned citizens do not exist; sustainability is personal";
            default -> "the standard road: production, rents and the spend loop";
        };
    }

    // ------------------------------------------------------------ runway (the reserves behavior)

    /**
     * One day's NET operating burn for a faction's citizen body:
     * the wage loop's unrecovered share (wages × (1 − spend
     * fraction)) plus the burned admin fee, per citizen, minus
     * yesterday's measured industry income. Spend-back is counted
     * in the (1 − spendFraction) term because §16 returns exactly
     * that fraction of wages to the treasury the same day.
     * Negative or zero = the town is covering its citizen costs
     * from industry alone (sustainable at any treasury).
     */
    public static double dailyNetBurn(int citizens, double baseWage, double spendFraction,
                                      double adminFeePerCitizen, double industryIncomeYesterday) {
        if (citizens <= 0) return -Math.max(0, industryIncomeYesterday);
        double frac = Math.max(0, Math.min(1, spendFraction));
        double perCitizen = Math.max(0, baseWage) * (1 - frac) + Math.max(0, adminFeePerCitizen);
        return citizens * perCitizen - Math.max(0, industryIncomeYesterday);
    }

    /**
     * Runway in whole days: how long the treasury in hand covers
     * the daily net burn before it is EMPTY. A non-positive burn
     * is an infinite runway ({@link Integer#MAX_VALUE}) — the
     * town is not draining. The §65 Director rule compares this
     * against director.sustainability-runway-days: below the
     * threshold, expansion pauses and the income base goes first.
     */
    public static int runwayDays(double treasury, double dailyNetBurn) {
        if (dailyNetBurn <= 0) return Integer.MAX_VALUE;
        if (treasury <= 0) return 0;
        return (int) Math.floor(treasury / dailyNetBurn);
    }

    // ------------------------------------------------------------ the operating ledger

    /** One sellable good's day: units produced, the unit price, and the §56.3 daily cap in units for the seller's scope. */
    public record GoodLine(int unitsProduced, double unitPrice, int dailyCapUnits) {
        /** What actually sells today: production, never more than the guardrail cap lets through. */
        public int unitsSold() { return Math.max(0, Math.min(unitsProduced, dailyCapUnits)); }
        public double income() { return unitsSold() * Math.max(0, unitPrice); }
    }

    /**
     * One day of a town's operating account (SPEC §65.2). OUT:
     * wages (gross — the recovery is an IN line, never netted in
     * hiding), the burned admin fees, claim upkeep (external,
     * ArgutusFactions), bought food. IN: the §16 spend-back, §56
     * industry sales (cap-limited), §52/§53 rent actually
     * collected, §63 tourism spend. Investment (claim purchases,
     * build contracts/imports) is NOT in this record — it is
     * reported separately by design (§65 brief).
     */
    public record Ledger(double wagesOut, double adminOut, double upkeepOut, double boughtFoodOut,
                         double spendBackIn, double industrySalesIn, double rentIn, double tourismIn) {
        public double totalOut() { return wagesOut + adminOut + upkeepOut + boughtFoodOut; }
        public double totalIn() { return spendBackIn + industrySalesIn + rentIn + tourismIn; }
        public double net() { return totalIn() - totalOut(); }
        /** Net as a percentage of the day's spend — the margin the shocks eat first. */
        public double marginPct() {
            double out = totalOut();
            return out <= 0 ? 0 : 100.0 * net() / out;
        }
    }

    /**
     * Build one day's ledger from the town's shape. Industry
     * staff are paid at baseWage × staffWageMult (the §57 fascist
     * syndicate floor is 1.10; pass 1.0 where no floor applies);
     * every paid citizen's spend-back is spendFraction × their
     * wage (§16 as shipped). Food lines are the caller's: a
     * self-provisioning town passes boughtFood = 0 and counts no
     * food sales (its food industries feed the chest, and the
     * chest's reserve is resilience, not income).
     */
    public static Ledger cityLedger(int citizens, int industryStaff, double baseWage, double staffWageMult,
                                    double spendFraction, double adminFeePerCitizen, double upkeepPerDay,
                                    List<GoodLine> materialGoods, double rentPerTenant, int tenants,
                                    double tourismPerDay, double boughtFoodPerDay) {
        int staff = Math.max(0, Math.min(citizens, industryStaff));
        double wages = staff * baseWage * Math.max(0, staffWageMult) + (citizens - staff) * baseWage;
        double spendBack = Math.max(0, Math.min(1, spendFraction)) * wages;
        double sales = 0;
        if (materialGoods != null) for (GoodLine g : materialGoods) if (g != null) sales += g.income();
        return new Ledger(wages, Math.max(0, adminFeePerCitizen) * citizens, Math.max(0, upkeepPerDay),
                Math.max(0, boughtFoodPerDay), spendBack, sales,
                Math.max(0, rentPerTenant) * Math.max(0, tenants), Math.max(0, tourismPerDay));
    }

    // ------------------------------------------------------------ the bad-month stress ledger

    /**
     * The SPEC §65.5 shock schedule, as named constants — a bad
     * month, not a worst case: a price swing on the main output
     * (days 4–10, −40%), a failed food stretch (days 9–15; the
     * town's 3-day food reserve covers days 9–11, contract food
     * is bought days 12–15), two citizens lost to death/turnover
     * (days 12 and 20; each vacancy runs 3 days — the replacement
     * lag — and the refill costs one hire fee, landing days 15
     * and 23), and a disrupted week (days 22–28, industry income
     * halved). Population and qualifying count dip to 19 during
     * each vacancy and recover when the replacement lands.
     */
    public static final int STRESS_DAYS = 30;

    /** One simulated day of the stress month. */
    public record StressDay(int day, double net, double treasuryAfter, int population, int qualifying) {}

    /** The stress month's outcome: closing state plus the worst day the treasury saw. */
    public record StressResult(double startTreasury, double endTreasury, double minTreasury,
                               int endPopulation, int endQualifying, List<StressDay> days) {
        /** The city is intact: it ends above its (closing-balance) reserve floor, never breached the flat floor, and its people came back. */
        public boolean intact(double floorRatio, double flatFloor, int startPopulation) {
            double endFloor = Math.max(flatFloor, endTreasury * Math.max(0, Math.min(1, floorRatio)));
            return endTreasury > endFloor && minTreasury > flatFloor
                    && endPopulation == startPopulation && endQualifying == startPopulation;
        }
    }

    /**
     * Simulate the bad month over a base day (the well-run
     * ledger's net and income lines). vacancyNetPerDay is the
     * daily cost of one empty chair: the lost industry income
     * net of the saved wage-loop cost (a vacancy is NOT a saving
     * — the chair's sales exceed its unrecovered wage share).
     */
    public static StressResult stressMonth(double startTreasury, double baseDailyNet,
                                           double mainGoodIncomePerDay, double industryIncomePerDay,
                                           double foodBuyPerDay, double hireFee, double vacancyNetPerDay,
                                           int startPopulation) {
        List<StressDay> days = new ArrayList<>();
        double treasury = startTreasury;
        double min = startTreasury;
        int endPop = startPopulation, endQual = startPopulation;
        for (int day = 1; day <= STRESS_DAYS; day++) {
            double net = baseDailyNet;
            if (day >= 4 && day <= 10) net -= 0.40 * Math.max(0, mainGoodIncomePerDay);       // price swing on the main output
            if (day >= 12 && day <= 15) net -= Math.max(0, foodBuyPerDay);                    // failed food stretch, reserve spent
            boolean vacancy = (day >= 12 && day <= 14) || (day >= 20 && day <= 22);           // two chairs empty, 3 days each
            if (vacancy) net -= Math.max(0, vacancyNetPerDay);
            if (day == 15 || day == 23) net -= Math.max(0, hireFee);                          // the replacements are hired
            if (day >= 22 && day <= 28) net -= 0.50 * Math.max(0, industryIncomePerDay);      // the disrupted week
            treasury += net;
            min = Math.min(min, treasury);
            int pop = vacancy ? startPopulation - 1 : startPopulation;
            endPop = pop;
            endQual = pop;
            days.add(new StressDay(day, net, treasury, pop, pop));
        }
        return new StressResult(startTreasury, treasury, min, endPop, endQual, List.copyOf(days));
    }
}
