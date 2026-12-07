package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The wage day, judged before a single coin moves (SPEC §82,
 * NPCs 1.5.46 — the auto-pay fix). Pure logic: NpcManager gathers
 * the roster's dues and the day-start resources; this class
 * settles the day on paper; the manager then executes the plan
 * exactly — a wage is delivered whole (purse credited, food
 * drawn) or not withdrawn at all.
 *
 * THE BUG THIS REPLACES (diagnosed 2026-12-06): the old beat
 * withdrew each wage FIRST and drew food SECOND, judging the day
 * paid only when both happened, in fixed roster order, against a
 * Factions LOCAL ledger that was synced from the shared record
 * twenty seconds AFTER the beat ran. Three failures compounded:
 * a paid-but-unfed wage was withdrawn and destroyed (never
 * credited, never refunded); whoever sat at the tail of the
 * roster failed every short day while the head never did (Bolg
 * 3 unpaid days, Aerie 0, against a shared treasury of 5,170);
 * and the beat judged stale money while post-wage passes drained
 * the same local ledger invisibly.
 *
 * THE SETTLEMENT: owners are judged independently, citizens in
 * roster order within their owner. A citizen SETTLES when the
 * owner's remaining treasury covers wage + admin fee AND the
 * owner's remaining chest covers their food; both amounts are
 * then deducted from the running balances. Otherwise the citizen
 * is SHORT and NOTHING is deducted for them — no wage withdrawn,
 * no food eaten, no fee taken. A shortfall is therefore a
 * property of the day's real resources, never of one citizen's
 * luck, and the plan names — per owner — every citizen the chest
 * could not feed (the unfed), so a short chest is an
 * operator-visible event the morning it starts.
 *
 * The manager executes the plan verdict-for-verdict: a SETTLED
 * citizen's wage is withdrawn and their food drawn (a draw that
 * somehow still fails refunds the wage on the spot — the wage is
 * never destroyed); a SHORT citizen is not touched at all. Spend
 * returns during the loop land in the treasuries for TOMORROW's
 * judgement; they do not rewrite today's plan.
 */
public final class WageDayMath {
    private WageDayMath() {}

    /** One main-path citizen's due for the day: wage (post union floor), the citizens' admin fee (0 for non-citizens), and their food draw in items. */
    public record Due(String recordId, String name, String ownerKey, double wage, double adminFee, int foodItems) {
        public double moneyDue() { return wage + adminFee; }
    }

    public enum Verdict { SETTLED, SHORT }

    /**
     * The judged day: a verdict per record id, and — per owner key —
     * the names of the citizens the chest could not feed at their
     * turn (food was a binding constraint on their shortfall).
     */
    public record Judgement(Map<String, Verdict> verdicts, Map<String, List<String>> unfedByOwner) {
        public Verdict verdict(String recordId) { return verdicts.getOrDefault(recordId, Verdict.SHORT); }
        public boolean coversAll() { return verdicts.values().stream().allMatch(v -> v == Verdict.SETTLED); }
        public List<String> unfed(String ownerKey) { return unfedByOwner.getOrDefault(ownerKey, List.of()); }
    }

    /**
     * Judge the day. Roster order is settlement order. Treasury and
     * food are judged per owner key; an owner missing from a map
     * reads as zero of that resource.
     */
    public static Judgement judge(List<Due> roster, Map<String, Double> treasuryByOwner, Map<String, Integer> foodByOwner) {
        Map<String, Double> money = new LinkedHashMap<>(treasuryByOwner);
        Map<String, Integer> food = new LinkedHashMap<>(foodByOwner);
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, List<String>> unfed = new LinkedHashMap<>();
        for (Due d : roster) {
            double m = money.getOrDefault(d.ownerKey(), 0.0);
            int f = food.getOrDefault(d.ownerKey(), 0);
            boolean moneyOk = m >= d.moneyDue();
            boolean foodOk = f >= d.foodItems();
            if (moneyOk && foodOk) {
                verdicts.put(d.recordId(), Verdict.SETTLED);
                money.put(d.ownerKey(), m - d.moneyDue());
                food.put(d.ownerKey(), f - d.foodItems());
            } else {
                verdicts.put(d.recordId(), Verdict.SHORT);
                if (!foodOk) unfed.computeIfAbsent(d.ownerKey(), k -> new ArrayList<>()).add(d.name());
            }
        }
        Map<String, List<String>> unfedCopy = new LinkedHashMap<>();
        unfed.forEach((k, v) -> unfedCopy.put(k, List.copyOf(v)));
        return new Judgement(Map.copyOf(verdicts), Map.copyOf(unfedCopy));
    }
}
