package com.argutus.npcs.logic;

import com.argutus.npcs.model.NpcKind;
import com.argutus.npcs.model.NpcRecord;
import com.argutus.npcs.model.NpcRole;
import com.argutus.npcs.model.OwnerType;
import com.argutus.npcs.store.NpcFactionStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.DonorMath.*;

/**
 * §41 (NPCs 1.5.6, Tyler orders 2026-11-28 "give recognition to
 * people who donate their personal staff to the town" + "add it"
 * + "push it when ready"): donor recognition. Under test: the
 * title ladder with every boundary pinned, the ledger's
 * increment/count semantics (first-gift sequence kept, name
 * refreshed, input never mutated), the Roll of Honour ordering
 * (count desc, first-gift seniority breaks ties), per-faction
 * isolation (ledgers are separate books — gifts in one say
 * nothing about another), the citizen provenance round-trip,
 * and the ledger's persistence round-trip through the Director
 * book (pre-1.5.6 saves load as an empty ledger).
 */
class DonorMathTest {

    private static final String A = UUID.randomUUID().toString();
    private static final String B = UUID.randomUUID().toString();
    private static final String C = UUID.randomUUID().toString();

    private static Map<String, Object> gifts(String donor, String name, int times) {
        Map<String, Object> l = emptyLedger();
        for (int i = 0; i < times; i++) l = recordGift(l, donor, name);
        return l;
    }

    // ------------------------------------------------------------ the title ladder

    @Test
    void titleLadderBoundariesArePinned() {
        assertEquals("", titleFor(0));
        assertEquals("", titleFor(-3));
        assertEquals("Benefactor", titleFor(1));
        assertEquals("Benefactor", titleFor(2));
        assertEquals("Patron", titleFor(3));
        assertEquals("Patron", titleFor(4));
        assertEquals("Pillar", titleFor(5));
        assertEquals("Pillar", titleFor(9));
        assertEquals("Founder", titleFor(10));
        assertEquals("Founder", titleFor(11));
        assertEquals("Founder", titleFor(250));
    }

    // ------------------------------------------------------------ ledger semantics

    @Test
    void firstGiftEntersAtOneWithTheFirstSequence() {
        Map<String, Object> l = recordGift(emptyLedger(), A, "Steve");
        assertEquals(1, countOf(l, A));
        assertEquals(0, countOf(l, B));
        assertEquals(List.of(new Gift(A, "Steve", 1, 0)), roll(l));
    }

    @Test
    void repeatGiftsCountUpKeepSequenceAndRefreshTheName() {
        Map<String, Object> l = recordGift(emptyLedger(), A, "Steve");
        l = recordGift(l, B, "Alex");
        l = recordGift(l, A, "SteveNewName"); // renamed since the first gift
        assertEquals(2, countOf(l, A));
        assertEquals(1, countOf(l, B));
        // A keeps first-gift sequence 0; the roll shows the CURRENT name.
        assertEquals(List.of(new Gift(A, "SteveNewName", 2, 0), new Gift(B, "Alex", 1, 1)), roll(l));
    }

    @Test
    void recordGiftNeverMutatesTheInputLedger() {
        Map<String, Object> before = gifts(A, "Steve", 2);
        Map<String, Object> after = recordGift(before, A, "Steve");
        assertEquals(2, countOf(before, A));
        assertEquals(3, countOf(after, A));
    }

    @Test
    void countOfHandlesAbsentDonorsAndNullLedgers() {
        assertEquals(0, countOf(emptyLedger(), A));
        assertEquals(0, countOf(null, A));
        assertTrue(roll(null).isEmpty());
        assertTrue(rollLines(null).isEmpty());
    }

    // ------------------------------------------------------------ the roll

    @Test
    void rollSortsByCountThenFirstGiftSeniority() {
        Map<String, Object> l = emptyLedger();
        l = recordGift(l, A, "Ann");            // first donor overall
        l = recordGift(l, B, "Bo");
        l = recordGift(l, C, "Cy");
        l = recordGift(l, C, "Cy");
        l = recordGift(l, B, "Bo");
        l = recordGift(l, B, "Bo");
        l = recordGift(l, A, "Ann");
        // counts: A=2 (first), B=3, C=2 (last) → B leads; A outranks C on seniority.
        assertEquals(List.of("Patron Bo — 3 gifted", "Benefactor Ann — 2 gifted", "Benefactor Cy — 2 gifted"),
                rollLines(l));
    }

    @Test
    void rollEntryFormatCarriesTheTitle() {
        assertEquals("Benefactor Alex — 1 gifted", rollEntry(new Gift(A, "Alex", 1, 0)));
        assertEquals("Founder Steve — 10 gifted", rollEntry(new Gift(B, "Steve", 10, 0)));
    }

    @Test
    void ledgersArePerFactionBooks() {
        // Two factions, two books: the same player's gifts in one
        // ledger are invisible in the other (isolation by construction).
        Map<String, Object> argutus = gifts(A, "Steve", 10);
        Map<String, Object> elsewhere = emptyLedger();
        assertEquals("Founder", titleFor(countOf(argutus, A)));
        assertEquals(0, countOf(elsewhere, A));
        assertEquals("", titleFor(countOf(elsewhere, A)));
        elsewhere = recordGift(elsewhere, A, "Steve");
        assertEquals(10, countOf(argutus, A)); // untouched by the other book's gift
        assertEquals(1, countOf(elsewhere, A));
    }

    // ------------------------------------------------------------ provenance (the citizen's side)

    @Test
    void provenanceRoundTripsThroughTheRecordCodec() {
        var r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.FARMER,
                OwnerType.FACTION, UUID.randomUUID().toString(), "Gifted");
        assertEquals("", r.giftedByName()); // born citizens carry no provenance
        r.setGiftedBy(A);
        r.setGiftedByName("Steve");
        Map<String, Object> m = r.toMap();
        assertEquals(A, m.get("gifted-by"));
        assertEquals("Steve", m.get("gifted-by-name"));
        NpcRecord back = NpcRecord.fromMap(m);
        assertEquals(A, back.giftedBy());
        assertEquals("Steve", back.giftedByName());
    }

    @Test
    void pre156RecordsLoadWithNoProvenance() {
        var r = new NpcRecord(UUID.randomUUID(), NpcKind.CITIZEN, NpcRole.FARMER,
                OwnerType.FACTION, UUID.randomUUID().toString(), "Old");
        Map<String, Object> m = r.toMap();
        m.remove("gifted-by");
        m.remove("gifted-by-name");
        NpcRecord back = NpcRecord.fromMap(m); // must not throw, must read blank
        assertEquals("", back.giftedBy());
        assertEquals("", back.giftedByName());
    }

    // ------------------------------------------------------------ persistence (the Director book)

    @Test
    void ledgerRoundTripsThroughTheDirectorBook() {
        Map<String, Object> l = emptyLedger();
        l = recordGift(l, A, "Steve");
        l = recordGift(l, B, "Alex");
        l = recordGift(l, A, "Steve");
        var e = new NpcFactionStore.DirectorEntry();
        e.factionId = "fac-1";
        e.donors = l;
        var back = NpcFactionStore.DirectorEntry.fromMap(e.toMap());
        assertEquals(l, back.donors);
        assertEquals(2, countOf(back.donors, A));
        assertEquals(rollLines(l), rollLines(back.donors)); // order + sequences survive
    }

    @Test
    void pre156DirectorBooksLoadAnEmptyLedger() {
        var e = new NpcFactionStore.DirectorEntry();
        e.factionId = "fac-1";
        Map<String, Object> m = e.toMap();
        m.remove("donors");
        var back = NpcFactionStore.DirectorEntry.fromMap(m); // absent key: clean slate, no error
        assertTrue(back.donors.isEmpty());
        assertTrue(rollLines(back.donors).isEmpty());
    }
}
