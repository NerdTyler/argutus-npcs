package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Player contributor recognition (SPEC §72, NPCs 1.5.34) — the
 * THIRD Director-book ledger, beside §41's {@link DonorMath}
 * (citizens, count-shaped) and §71's {@link CompanyDonorMath}
 * (company coin). Neither sibling is bent: this ledger is
 * PLAYER-shaped and VALUE-shaped — keyed by player UUID, each
 * value {name, value, acts, first, unbonused, net, capday,
 * capused}: lifetime credited VALUE given to this faction
 * (player coin gifts + goods, deposit-time priced), the count
 * of contribution acts, the first-gift sequence, the §72.6
 * bonus engine's unbonused accumulator, the §72.5 anti-cycling
 * netting state (per material: {deposited, withdrawn,
 * highwater}), and the daily-cap state (credited goods value
 * booked on capday). Ledgers are PER-FACTION by construction
 * (one lives in each faction's Director book,
 * DirectorEntry.contributors) — standing is per-faction
 * (Tyler's settled Q3); the per-town memory of each act lives
 * in the faction's activity book, not here.
 *
 * TITLES — §71's settled Q1, inherited (Tyler's settled §72
 * Q1): the §41 words on the shared ladder 250 Benefactor ·
 * 1,000 Patron · 2,500 Pillar · 7,500 Founder, delegated to
 * {@link CompanyDonorMath#titleFor} so the vocabulary can
 * never drift between the facing pages of the same book.
 *
 * (Named ContributorMath, not the brief's ContributionMath:
 * that name is taken by §25's Phase 9 membership scoring,
 * which is not bent either.)
 */
public final class ContributorMath {
    private ContributorMath() {}

    /** §72.5 backstop: credited GOODS value per giver per faction per day (coin gifts are exempt — coin cannot cycle). */
    public static final double DEFAULT_DAILY_VALUE_CAP = 500;

    /** One player's standing on this faction's contributor roll, resolved for display. */
    public record Standing(String player, String name, double value, int acts, long firstSeq, double unbonused) {}

    /** Per-(giver, material) netting counters (§72.5): the gift stands, the same goods can't be given twice. */
    public record NetState(long deposited, long withdrawn, long highwater) {
        public static final NetState ZERO = new NetState(0, 0, 0);
        /** The giver's current net position for the material: deposited − withdrawn. */
        public long net() { return deposited - withdrawn; }
    }

    /** The priced outcome of one deposit against the netting state + the daily cap. */
    public record DepositResult(NetState net, double creditedValue) {}

    /** The outcome of one withdrawal against the netting state. */
    public record WithdrawResult(NetState net, boolean reclaimed) {}

    public static String titleFor(double value) { return CompanyDonorMath.titleFor(value); }
    public static String fmt(double amount) { return CompanyDonorMath.fmt(amount); }
    public static Map<String, Object> emptyLedger() { return new LinkedHashMap<>(); }

    // ------------------------------------------------------------ entry access (house map shape)

    private static double numOfEntry(Object v, String key) {
        if (v instanceof Map<?, ?> e && e.get(key) instanceof Number n) return n.doubleValue();
        return 0;
    }

    private static long firstOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("first") instanceof Number n) return n.longValue();
        return Long.MAX_VALUE;
    }

    private static String nameOfEntry(Object v) {
        if (v instanceof Map<?, ?> e) {
            Object n = e.get("name");
            return n == null ? "" : String.valueOf(n);
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> netMapOf(Object entry) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (entry instanceof Map<?, ?> e && e.get("net") instanceof Map<?, ?> net) {
            for (var en : net.entrySet()) {
                Map<String, Object> c = new LinkedHashMap<>();
                if (en.getValue() instanceof Map<?, ?> cm) cm.forEach((k, val) -> c.put(String.valueOf(k), val));
                out.put(String.valueOf(en.getKey()), c);
            }
        }
        return out;
    }

    private static Map<String, Object> copyEntry(Object v) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", nameOfEntry(v));
        e.put("value", numOfEntry(v, "value"));
        e.put("acts", (int) numOfEntry(v, "acts"));
        e.put("first", firstOfEntry(v) == Long.MAX_VALUE ? 0L : firstOfEntry(v));
        e.put("unbonused", numOfEntry(v, "unbonused"));
        e.put("net", netMapOf(v));
        e.put("capday", (long) numOfEntry(v, "capday"));
        e.put("capused", numOfEntry(v, "capused"));
        return e;
    }

    private static Map<String, Object> copyLedger(Map<String, Object> ledger) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ledger != null) for (var en : ledger.entrySet()) out.put(en.getKey(), copyEntry(en.getValue()));
        return out;
    }

    private static Map<String, Object> entryFor(Map<String, Object> ledgerCopy, String playerUuid, String name) {
        Object existing = ledgerCopy.get(playerUuid);
        if (existing instanceof Map<?, ?>) {
            @SuppressWarnings("unchecked") Map<String, Object> e = (Map<String, Object>) existing;
            if (name != null && !name.isBlank()) e.put("name", name);
            return e;
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name == null ? "" : name);
        e.put("value", 0.0);
        e.put("acts", 0);
        e.put("first", (long) ledgerCopy.size());
        e.put("unbonused", 0.0);
        e.put("net", new LinkedHashMap<String, Object>());
        e.put("capday", -1L);
        e.put("capused", 0.0);
        ledgerCopy.put(playerUuid, e);
        return e;
    }

    // ------------------------------------------------------------ readings

    public static double valueOf(Map<String, Object> ledger, String playerUuid) {
        if (ledger == null || playerUuid == null) return 0;
        return numOfEntry(ledger.get(playerUuid), "value");
    }

    public static double unbonusedOf(Map<String, Object> ledger, String playerUuid) {
        if (ledger == null || playerUuid == null) return 0;
        return numOfEntry(ledger.get(playerUuid), "unbonused");
    }

    /** Credited goods value this giver has booked in this faction on this day (the §72.5 cap state). */
    public static double capUsedOn(Map<String, Object> ledger, String playerUuid, long day) {
        if (ledger == null || playerUuid == null) return 0;
        Object v = ledger.get(playerUuid);
        if ((long) numOfEntry(v, "capday") != day) return 0;
        return numOfEntry(v, "capused");
    }

    public static double capRemaining(Map<String, Object> ledger, String playerUuid, long day, double cap) {
        return Math.max(0, cap - capUsedOn(ledger, playerUuid, day));
    }

    /** The giver's netting counters for one material (ZERO when they have never touched it here). */
    public static NetState netOf(Map<String, Object> ledger, String playerUuid, String material) {
        if (ledger == null || playerUuid == null || material == null) return NetState.ZERO;
        Object net = netMapOf(ledger.get(playerUuid)).get(material);
        if (!(net instanceof Map<?, ?> cm)) return NetState.ZERO;
        return new NetState(numOf(cm, "deposited"), numOf(cm, "withdrawn"), numOf(cm, "highwater"));
    }

    private static long numOf(Map<?, ?> m, String key) {
        return m.get(key) instanceof Number n ? n.longValue() : 0;
    }

    // ------------------------------------------------------------ §72.5 netting (pure)

    /**
     * Price one deposit of {@code count} units at {@code unitPrice}
     * against the netting state and the remaining daily cap.
     * Credited value books ONLY on the units by which the net
     * position rises ABOVE its previous highwater, and never more
     * than the cap leaves room for. Re-depositing goods once
     * withdrawn refills toward the highwater and books exactly 0.
     * The goods land regardless — only the CREDIT is netted.
     */
    public static DepositResult depositCredit(NetState s, int count, double unitPrice, double capRemaining) {
        if (s == null) s = NetState.ZERO;
        if (count <= 0) return new DepositResult(s, 0);
        long deposited = s.deposited() + count;
        long net = deposited - s.withdrawn();
        long above = Math.max(0, net - s.highwater());
        double raw = above * Math.max(0, unitPrice);
        double credited = Math.min(raw, Math.max(0, capRemaining));
        credited = Math.round(credited * 100.0) / 100.0;
        long highwater = Math.max(s.highwater(), net);
        return new DepositResult(new NetState(deposited, s.withdrawn(), highwater), credited);
    }

    /**
     * Book one withdrawal of {@code count} units: the net position
     * falls; lifetime credited value NEVER un-books (the gift
     * stood). {@code reclaimed} is true when the withdrawal drops
     * the net position below its highwater — the book remembers
     * both directions (a RECLAIMED activity entry).
     */
    public static WithdrawResult applyWithdrawal(NetState s, int count) {
        if (s == null) s = NetState.ZERO;
        if (count <= 0) return new WithdrawResult(s, false);
        long withdrawn = s.withdrawn() + count;
        long net = s.deposited() - withdrawn;
        return new WithdrawResult(new NetState(s.deposited(), withdrawn, s.highwater()), net < s.highwater());
    }

    // ------------------------------------------------------------ bookings (return NEW ledgers)

    /**
     * Book one priced goods deposit: the netting state is replaced
     * with the deposit's outcome, credited value joins lifetime
     * value + the unbonused accumulator + today's cap usage, and
     * the act counts even when it credits 0 (unpriced or netted —
     * the act is still logged, §72.4).
     */
    public static Map<String, Object> recordGoods(Map<String, Object> ledger, String playerUuid,
                                                  String name, String material, NetState newNet,
                                                  double creditedValue, long day) {
        Map<String, Object> out = copyLedger(ledger);
        if (playerUuid == null || material == null || newNet == null) return out;
        Map<String, Object> e = entryFor(out, playerUuid, name);
        double credited = Math.max(0, creditedValue);
        e.put("value", numOfEntry(e, "value") + credited);
        e.put("unbonused", numOfEntry(e, "unbonused") + credited);
        e.put("acts", (int) numOfEntry(e, "acts") + 1);
        @SuppressWarnings("unchecked") Map<String, Object> net = (Map<String, Object>) e.get("net");
        Map<String, Object> counters = new LinkedHashMap<>();
        counters.put("deposited", newNet.deposited());
        counters.put("withdrawn", newNet.withdrawn());
        counters.put("highwater", newNet.highwater());
        net.put(material, counters);
        if ((long) numOfEntry(e, "capday") != day) { e.put("capday", day); e.put("capused", credited); }
        else e.put("capused", numOfEntry(e, "capused") + credited);
        return out;
    }

    /** Book a withdrawal's netting state only — no value, no act, no cap movement. No entry is created for a stranger. */
    public static Map<String, Object> recordWithdrawal(Map<String, Object> ledger, String playerUuid,
                                                       String material, NetState newNet) {
        Map<String, Object> out = copyLedger(ledger);
        if (playerUuid == null || material == null || newNet == null) return out;
        Object existing = out.get(playerUuid);
        if (!(existing instanceof Map<?, ?>)) return out;
        @SuppressWarnings("unchecked") Map<String, Object> e = (Map<String, Object>) existing;
        @SuppressWarnings("unchecked") Map<String, Object> net = (Map<String, Object>) e.get("net");
        Map<String, Object> counters = new LinkedHashMap<>();
        counters.put("deposited", newNet.deposited());
        counters.put("withdrawn", newNet.withdrawn());
        counters.put("highwater", newNet.highwater());
        net.put(material, counters);
        return out;
    }

    /**
     * Book one player COIN gift at full face value (§72.9's
     * completeness rail). Coin is exempt from the daily cap and
     * from netting — it leaves the player's purse for the
     * treasury in one audited motion and cannot cycle.
     */
    public static Map<String, Object> recordCoin(Map<String, Object> ledger, String playerUuid,
                                                 String name, double amount) {
        Map<String, Object> out = copyLedger(ledger);
        if (playerUuid == null || amount <= 0) return out;
        Map<String, Object> e = entryFor(out, playerUuid, name);
        e.put("value", numOfEntry(e, "value") + amount);
        e.put("unbonused", numOfEntry(e, "unbonused") + amount);
        e.put("acts", (int) numOfEntry(e, "acts") + 1);
        return out;
    }

    /** Zero one contributor's unbonused accumulator — called ONLY after a successful bonus payment (§72.6). */
    public static Map<String, Object> clearUnbonused(Map<String, Object> ledger, String playerUuid) {
        Map<String, Object> out = copyLedger(ledger);
        Object existing = out.get(playerUuid);
        if (existing instanceof Map<?, ?>) {
            @SuppressWarnings("unchecked") Map<String, Object> e = (Map<String, Object>) existing;
            e.put("unbonused", 0.0);
        }
        return out;
    }

    // ------------------------------------------------------------ the roll + the merged reading (§72.2)

    /** The contributor roll: credited value descending; ties break by first-gift seniority (DonorMath's rule). */
    public static List<Standing> roll(Map<String, Object> ledger) {
        List<Standing> out = new ArrayList<>();
        if (ledger != null) {
            for (var en : ledger.entrySet()) {
                double v = numOfEntry(en.getValue(), "value");
                if (v <= 0) continue;
                out.add(new Standing(en.getKey(), nameOfEntry(en.getValue()), v,
                        (int) numOfEntry(en.getValue(), "acts"), firstOfEntry(en.getValue()),
                        numOfEntry(en.getValue(), "unbonused")));
            }
        }
        out.sort((a, b) -> {
            int byValue = Double.compare(b.value(), a.value());
            return byValue != 0 ? byValue : Long.compare(a.firstSeq(), b.firstSeq());
        });
        return out;
    }

    /** One contributor roll line: "<Title> <name> — <value> contributed" (the player's verb is CONTRIBUTED). */
    public static String rollEntry(Standing s) {
        String title = titleFor(s.value());
        return (title.isBlank() ? "" : title + " ") + s.name() + " — " + fmt(s.value()) + " contributed";
    }

    public static List<String> rollLines(Map<String, Object> ledger) {
        List<String> out = new ArrayList<>();
        for (Standing s : roll(ledger)) out.add(rollEntry(s));
        return out;
    }

    /** One line of the MERGED Contributions reading (§72.2): species carried in the verb. */
    public record MergedEntry(String name, double value, long firstSeq, boolean company) {}

    /**
     * The merged Contributions ordering: §72 player contributors
     * and §71 company donors in ONE value ordering (value
     * descending, first-gift seniority breaks ties). The city's
     * memory does not care about the giver's legal form; the
     * line's verb remembers it.
     */
    public static List<MergedEntry> mergedRoll(Map<String, Object> contributors, Map<String, Object> companyDonors) {
        List<MergedEntry> out = new ArrayList<>();
        for (Standing s : roll(contributors)) out.add(new MergedEntry(s.name(), s.value(), s.firstSeq(), false));
        for (CompanyDonorMath.Gift g : CompanyDonorMath.roll(companyDonors))
            out.add(new MergedEntry(g.companyName(), g.total(), g.firstSeq(), true));
        out.sort((a, b) -> {
            int byValue = Double.compare(b.value(), a.value());
            return byValue != 0 ? byValue : Long.compare(a.firstSeq(), b.firstSeq());
        });
        return out;
    }

    public static String mergedEntryLine(MergedEntry e) {
        String title = titleFor(e.value());
        return (title.isBlank() ? "" : title + " ") + e.name() + " — " + fmt(e.value())
                + (e.company() ? " given" : " contributed");
    }

    public static List<String> mergedLines(Map<String, Object> contributors, Map<String, Object> companyDonors) {
        List<String> out = new ArrayList<>();
        for (MergedEntry e : mergedRoll(contributors, companyDonors)) out.add(mergedEntryLine(e));
        return out;
    }
}
