package com.argutus.npcs.logic;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Donor recognition (SPEC §41, NPCs 1.5.6 — Tyler's orders
 * 2026-11-28 19:12-19:14 EST: "give recognition to people who
 * donate their personal staff to the town" + "add it" + "push it
 * when ready"). Pure logic: the donor ledger arithmetic, the
 * title ladder, and the Roll of Honour ordering/formatting. The
 * runtime (NpcManager) owns the ledger's home — the receiving
 * faction's Director book (NpcFactionStore.DirectorEntry) — and
 * increments it ONLY on a completed §38 release.
 *
 * THE LEDGER SHAPE: a map keyed by donor player UUID; each value
 * is a map {name, count, first} — the donor's name at their
 * latest gift, their lifetime gift count IN THIS FACTION, and
 * the first-gift sequence (0-based order of first appearance in
 * this ledger). Ledgers are PER-FACTION by construction (one
 * lives in each faction's Director book): gifts to Argutus say
 * nothing about any other faction, and titles earned here are
 * held here. There is NO BACKFILL: §38 shipped minutes before
 * this honour layer and no release had ever completed, so every
 * ledger starts clean at zero.
 *
 * TITLES (lifetime gifts in the faction): 1 Benefactor ·
 * 3 Patron · 5 Pillar · 10 Founder. Below 1 there is no title.
 */
public final class DonorMath {
    private DonorMath() {}

    /** One donor's line on the Roll of Honour, resolved for display. */
    public record Gift(String donor, String donorName, int count, long firstSeq) {}

    /** The standing title for a lifetime gift count in one faction; "" when none is earned. */
    public static String titleFor(int gifts) {
        if (gifts >= 10) return "Founder";
        if (gifts >= 5) return "Pillar";
        if (gifts >= 3) return "Patron";
        if (gifts >= 1) return "Benefactor";
        return "";
    }

    /** An empty ledger (a faction nobody has gifted to yet). */
    public static Map<String, Object> emptyLedger() {
        return new LinkedHashMap<>();
    }

    private static int countOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("count") instanceof Number n) return n.intValue();
        return 0;
    }

    private static long firstOfEntry(Object v) {
        if (v instanceof Map<?, ?> e && e.get("first") instanceof Number n) return n.longValue();
        return Long.MAX_VALUE; // a malformed entry sorts last among its count, never first
    }

    private static String nameOfEntry(Object v) {
        if (v instanceof Map<?, ?> e) {
            Object n = e.get("name");
            return n == null ? "" : String.valueOf(n);
        }
        return "";
    }

    private static Map<String, Object> copyEntry(String name, int count, long first) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("count", count);
        e.put("first", first);
        return e;
    }

    /**
     * Record ONE completed gift. Returns a NEW ledger (the input
     * is never mutated): a first-time donor enters with count 1
     * and the next first-gift sequence; a returning donor keeps
     * their original sequence, gains a count, and their recorded
     * name refreshes to the name they bear at this gift.
     */
    public static Map<String, Object> recordGift(Map<String, Object> ledger, String donorUuid, String donorName) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (ledger != null) {
            for (var en : ledger.entrySet()) {
                Object v = en.getValue();
                out.put(en.getKey(), copyEntry(nameOfEntry(v), countOfEntry(v), firstOfEntry(v)));
            }
        }
        Object existing = out.get(donorUuid);
        if (existing == null) {
            out.put(donorUuid, copyEntry(donorName == null ? "" : donorName, 1, out.size()));
        } else {
            out.put(donorUuid, copyEntry(donorName == null ? "" : donorName,
                    countOfEntry(existing) + 1, firstOfEntry(existing)));
        }
        return out;
    }

    /** A donor's lifetime gift count in this ledger (0 when they have never gifted here). */
    public static int countOf(Map<String, Object> ledger, String donorUuid) {
        if (ledger == null) return 0;
        return countOfEntry(ledger.get(donorUuid));
    }

    /**
     * The Roll of Honour, resolved: gift count descending; ties
     * break by first-gift order (the earlier first gift stands
     * higher — seniority of generosity). Donors with no gifts
     * never appear.
     */
    public static List<Gift> roll(Map<String, Object> ledger) {
        List<Gift> out = new ArrayList<>();
        if (ledger != null) {
            for (var en : ledger.entrySet()) {
                int c = countOfEntry(en.getValue());
                if (c <= 0) continue;
                out.add(new Gift(en.getKey(), nameOfEntry(en.getValue()), c, firstOfEntry(en.getValue())));
            }
        }
        out.sort((a, b) -> {
            int byCount = Integer.compare(b.count(), a.count());
            return byCount != 0 ? byCount : Long.compare(a.firstSeq(), b.firstSeq());
        });
        return out;
    }

    /** One Roll of Honour line: "<Title> <name> — <n> gifted" (title omitted only when none is earned). */
    public static String rollEntry(Gift g) {
        String title = titleFor(g.count());
        return (title.isBlank() ? "" : title + " ") + g.donorName() + " — " + g.count() + " gifted";
    }

    /** The whole roll as formatted lines, in honour order. */
    public static List<String> rollLines(Map<String, Object> ledger) {
        List<String> out = new ArrayList<>();
        for (Gift g : roll(ledger)) out.add(rollEntry(g));
        return out;
    }
}
