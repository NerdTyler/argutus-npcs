package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** §36.2 mayoral elections: candidacy gate, citizen scoring, the tally and its deterministic tie-breaks. */
class ElectionMathTest {

    private ElectionMath.Candidate cand(String key, String name, boolean incumbent, double sat) {
        return new ElectionMath.Candidate(key, key.startsWith("P:"), name, 0, false, incumbent, sat, sat, sat);
    }

    @Test void oligarchyGateOnlyForOligarchy() {
        assertTrue(ElectionMath.oligarchyGateApplies("oligarchy"));
        assertTrue(ElectionMath.oligarchyGateApplies("OLIGARCHY"));
        assertFalse(ElectionMath.oligarchyGateApplies("republic"));
        assertFalse(ElectionMath.oligarchyGateApplies("collective"));
        assertFalse(ElectionMath.oligarchyGateApplies(null));
    }

    @Test void candidacyGateReadsPurseOrCompany() {
        var poor = new ElectionMath.Candidate("N:1", false, "Poor", 100, false, false, 0, 0, 0);
        var rich = new ElectionMath.Candidate("N:2", false, "Rich", 250, false, false, 0, 0, 0);
        var owner = new ElectionMath.Candidate("N:3", false, "Owner", 0, true, false, 0, 0, 0);
        assertFalse(ElectionMath.candidacyEligible(poor, TownMath.SelectionMode.ELECTION, 250));
        assertTrue(ElectionMath.candidacyEligible(rich, TownMath.SelectionMode.ELECTION, 250), "exactly at the threshold passes");
        assertTrue(ElectionMath.candidacyEligible(owner, TownMath.SelectionMode.ELECTION, 250), "company ownership is the other door");
        assertTrue(ElectionMath.candidacyEligible(poor, TownMath.SelectionMode.ELECTION, 0), "threshold 0 = open candidacy (republic/collective)");
        assertTrue(ElectionMath.candidacyEligible(poor, TownMath.SelectionMode.APPOINTMENT, 250), "the gate only exists inside elections");
    }

    @Test void citizenScoreJudgesTheIncumbentOnTheRecord() {
        var happy = cand("N:1", "Mayor", true, 1.0);
        assertEquals(1.05, ElectionMath.citizenScore(happy), 1e-9, "full satisfaction + the incumbency bonus");
        var failing = cand("N:1", "Mayor", true, 0.2);
        assertEquals(0.25, ElectionMath.citizenScore(failing), 1e-9);
        var challenger = cand("N:2", "New", false, 0.0);
        assertEquals(0.5, ElectionMath.citizenScore(challenger), 1e-9, "challengers run on the flat baseline, whatever the ratios say");
        assertTrue(ElectionMath.citizenScore(failing) < ElectionMath.citizenScore(challenger),
                "a badly-run town flips to the challenger");
    }

    @Test void citizenBlocFollowsTheScore() {
        var mayor = cand("N:1", "Mayor", true, 0.9);
        var rival = cand("N:2", "Rival", false, 0);
        var res = ElectionMath.tally(List.of(mayor, rival), 10, List.of());
        assertEquals("N:1", res.winnerKey());
        assertEquals(10, res.citizenVotes().get("N:1"), "the whole bloc backs the top scorer");
        assertEquals(0, res.citizenVotes().get("N:2"));
    }

    @Test void playerBallotsCanOverturnTheBloc() {
        var mayor = cand("N:1", "Mayor", true, 0.9);   // bloc: 4 citizens
        var rival = cand("P:9", "Rival", false, 0);
        var res = ElectionMath.tally(List.of(mayor, rival), 4, List.of("P:9", "P:9", "P:9", "P:9", "P:9"));
        assertEquals("P:9", res.winnerKey(), "5 player ballots beat a 4-citizen bloc");
        assertEquals(5, res.totals().get("P:9"));
    }

    @Test void tiedTopScoreSplitsTheBlocDeterministically() {
        var a = cand("N:1", "Anna", false, 0);
        var b = cand("N:2", "Berta", false, 0);
        var res = ElectionMath.tally(List.of(b, a), 5, List.of());
        assertEquals(3, res.citizenVotes().get("N:1"), "odd remainder goes one each in name order");
        assertEquals(2, res.citizenVotes().get("N:2"));
        assertEquals("N:1", res.winnerKey(), "the split leaves Anna ahead — name order decides");
    }

    @Test void totalTieBreaksByScoreThenIncumbencyThenName() {
        // Equal totals (bloc split 2/2 after a player ballot each way is impossible here; use 4 citizens, scores tied,
        // one ballot each): incumbent wins the score tie? scores are equal too, so incumbency decides.
        var mayor = cand("N:1", "Zed", true, 0.45);   // score 0.5 — exactly the challenger baseline
        var rival = cand("N:2", "Anna", false, 0);    // score 0.5
        var res = ElectionMath.tally(List.of(rival, mayor), 4, List.of());
        assertEquals(2, res.totals().get("N:1"));
        assertEquals(2, res.totals().get("N:2"));
        assertEquals("N:1", res.winnerKey(), "incumbency breaks the tie before names (Anna would win on name alone)");
        // And with no incumbent in the tie, name A->Z decides.
        var x = cand("N:3", "Xena", false, 0);
        var y = cand("N:4", "Yara", false, 0);
        assertEquals("N:3", ElectionMath.tally(List.of(y, x), 2, List.of()).winnerKey());
    }

    @Test void strayBallotsAndEmptyFields() {
        var solo = cand("N:1", "Solo", false, 0);
        var res = ElectionMath.tally(List.of(solo), 3, List.of("N:99", "P:zz"));
        assertEquals("N:1", res.winnerKey());
        assertEquals(3, res.totals().get("N:1"), "ballots for non-candidates are ignored, not errors");
        assertNull(ElectionMath.tally(List.of(), 5, List.of()).winnerKey(), "no candidates -> no winner");
        assertEquals("N:1", ElectionMath.tally(List.of(solo), 0, List.of()).winnerKey(), "zero citizens still seats the only candidate");
    }
}
