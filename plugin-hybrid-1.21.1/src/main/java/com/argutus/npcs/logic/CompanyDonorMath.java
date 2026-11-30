package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Company donor recognition (SPEC §71, NPCs 1.5.34) — the coin
 * ledger beside §41's {@link DonorMath}. Pure logic: DonorMath is
 * count-based (citizens released) and is NOT bent; this ledger is
 * MONEY-based — a map keyed by company UUID, each value
 * {name, total, gifts, first, ceo, standing}: the company's name
 * at its latest gift, lifetime COIN given TO THIS FACTION, gift
 * count, first-gift sequence, the CEO's name at the latest gift
 * (the personal-credit rows name company AND CEO), and a standing
 * note (the Theocracy row's tithe-standing). Ledgers are
 * PER-FACTION by construction (one lives in each faction's
 * Director book, DirectorEntry.companyDonors).
 *
 * TITLES — the §41 words on the §71 coin ladder (Tyler's settled
 * Q1/Q3): 250 Benefactor · 1,000 Patron · 2,500 Pillar ·
 * 7,500 Founder (cumulative coin to one faction).
 */
public final class CompanyDonorMath {
    private CompanyDonorMath() {}

    public static final double TITLE_BENEFACTOR = 250;
    public static final double TITLE_PATRON = 1_000;
    public static final double TITLE_PILLAR = 2_500;
    public static final double TITLE_FOUNDER = 7_500;

    /** One company's line on the company roll, resolved for display. */
    public record Gift(String company, String companyName, double total, int gifts, long firstSeq,
                       String ceoName, String standing) {}

    /** The standing title for cumulative coin given to one faction; "" below the first rung. */
    public static String titleFor(double total) {
        if (total >= TITLE_FOUNDER) return "Founder";
        if (total >= TITLE_PILLAR) return "Pillar";
        if (total >= TITLE_PATRON) return "Patron";
        if (total >= TITLE_BENEFACTOR) return "Benefactor";
        return "";
    }

    public static Map<String, Object> emptyLedger() { return new LinkedHashMap<>(); }

    private static double totalOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("total") instanceof Number n) return n.doubleValue();
        return 0;
    }

    private static int giftsOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("gifts") instanceof Number n) return n.intValue();
        return 0;
    }

    private static long firstOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("first") instanceof Number n) return n.longValue();
        return Long.MAX_VALUE;
    }

    private static String strOfEntry(Object v, String key) {
        if (v instanceof Map<?, ?> e) {
            Object n = e.get(key);
            return n == null ? "" : String.valueOf(n);
        }
        return "";
    }

    private static Map<String, Object> copyEntry(String name, double total, int gifts, long first,
                                                 String ceo, String standing) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("total", total);
        e.put("gifts", gifts);
        e.put("first", first);
        e.put("ceo", ceo);
        e.put("standing", standing);
        return e;
    }

    /**
     * Record ONE completed gift. Returns a NEW ledger (input never
     * mutated). A non-positive amount records nothing (a gift must
     * be worth something, §71.2). A first-time company enters with
     * the next first-gift sequence; a returning company keeps its
     * sequence, accumulates total + count, and refreshes name/CEO.
     */
    public static Map<String, Object> recordGift(Map<String, Object> ledger, String companyUuid,
                                                 String companyName, double amount, String ceoName) {
        return recordGift(ledger, companyUuid, companyName, amount, ceoName, null);
    }

    /** As {@link #recordGift} with a standing note (null keeps the prior standing). */
    public static Map<String, Object> recordGift(Map<String, Object> ledger, String companyUuid,
                                                 String companyName, double amount, String ceoName,
                                                 String standing) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ledger != null) {
            for (var en : ledger.entrySet()) {
                Object v = en.getValue();
                out.put(en.getKey(), copyEntry(strOfEntry(v, "name"), totalOfEntry(v), giftsOfEntry(v),
                        firstOfEntry(v), strOfEntry(v, "ceo"), strOfEntry(v, "standing")));
            }
        }
        if (companyUuid == null || amount <= 0) return out;
        Object existing = out.get(companyUuid);
        if (existing == null) {
            out.put(companyUuid, copyEntry(companyName == null ? "" : companyName, amount, 1, out.size(),
                    ceoName == null ? "" : ceoName, standing == null ? "" : standing));
        } else {
            out.put(companyUuid, copyEntry(companyName == null ? "" : companyName,
                    totalOfEntry(existing) + amount, giftsOfEntry(existing) + 1, firstOfEntry(existing),
                    ceoName == null ? strOfEntry(existing, "ceo") : ceoName,
                    standing == null ? strOfEntry(existing, "standing") : standing));
        }
        return out;
    }

    /** A company's lifetime coin given in this ledger (0 when it has never given here). */
    public static double totalOf(Map<String, Object> ledger, String companyUuid) {
        if (ledger == null || companyUuid == null) return 0;
        return totalOfEntry(ledger.get(companyUuid));
    }

    /** Total coin on the whole roll (the Collective row thanks the commons with this sum). */
    public static double rollTotal(Map<String, Object> ledger) {
        double sum = 0;
        if (ledger != null) for (Object v : ledger.values()) sum += totalOfEntry(v);
        return sum;
    }

    /**
     * The company roll, resolved: total given descending; ties
     * break by first-gift seniority (DonorMath's rule). Companies
     * with no gifts never appear.
     */
    public static List<Gift> roll(Map<String, Object> ledger) {
        List<Gift> out = new ArrayList<>();
        if (ledger != null) {
            for (var en : ledger.entrySet()) {
                double t = totalOfEntry(en.getValue());
                if (t <= 0) continue;
                Object v = en.getValue();
                out.add(new Gift(en.getKey(), strOfEntry(v, "name"), t, giftsOfEntry(v),
                        firstOfEntry(v), strOfEntry(v, "ceo"), strOfEntry(v, "standing")));
            }
        }
        out.sort((a, b) -> {
            int byTotal = Double.compare(b.total(), a.total());
            return byTotal != 0 ? byTotal : Long.compare(a.firstSeq(), b.firstSeq());
        });
        return out;
    }

    /** One roll line: "<Title> <Company> — <total> given" — the word GIVEN, never INVESTED (§71.7). */
    public static String rollEntry(Gift g) {
        String title = titleFor(g.total());
        return (title.isBlank() ? "" : title + " ") + g.companyName() + " — " + fmt(g.total()) + " given";
    }

    public static List<String> rollLines(Map<String, Object> ledger) {
        List<String> out = new ArrayList<>();
        for (Gift g : roll(ledger)) out.add(rollEntry(g));
        return out;
    }

    /** Coin as whole numbers when whole (house display shape). */
    public static String fmt(double amount) {
        if (amount == Math.floor(amount) && !Double.isInfinite(amount)) return Long.toString((long) amount);
        return String.format(java.util.Locale.ROOT, "%.2f", amount);
    }
}
