package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.List; import java.util.Map;
import com.argutus.npcs.logic.WageDayMath.Due;
import com.argutus.npcs.logic.WageDayMath.Verdict;

/**
 * §82 (1.5.46): the wage day is judged before any money moves. The
 * judgement IS the settlement plan: SETTLED citizens are paid and
 * fed as one act; SHORT citizens have nothing withdrawn — no wage,
 * no food, no admin fee — and a food-short citizen is named in the
 * owner's unfed list (the manager logs it the morning it starts).
 */
class WageDayMathTest {
    static Due citizen(String id, String name, String owner, double wage, double fee, int food) {
        return new Due(id, name, owner, wage, fee, food);
    }

    // The diagnosis case: the roster's TAIL is paid when the treasury
    // truly covers the roster — judgement is over the whole roster
    // against the whole balance, not first-come-first-served luck.
    @Test void tailOfRosterPaidWhenTreasuryCoversRoster() {
        var roster = List.of(
                citizen("a", "Aerie", "fac", 50, 1, 2),
                citizen("b", "Skye", "fac", 50, 1, 2),
                citizen("c", "Bolg", "fac", 50, 1, 2));
        var j = WageDayMath.judge(roster, Map.of("fac", 153.0), Map.of("fac", 6));
        assertEquals(Verdict.SETTLED, j.verdict("a"));
        assertEquals(Verdict.SETTLED, j.verdict("b"));
        assertEquals(Verdict.SETTLED, j.verdict("c"));
        assertTrue(j.coversAll());
        assertTrue(j.unfed("fac").isEmpty());
    }

    // The destroyed-wage case: paid-but-unfed can no longer happen —
    // a citizen the chest cannot feed is SHORT, and the simulation
    // proves the wage was never deducted: the NEXT citizen, whose
    // wage the untouched treasury still covers, settles.
    @Test void foodShortCitizenShortAndWageNeverDeducted() {
        var roster = List.of(
                citizen("a", "Aerie", "fac", 50, 1, 2),
                citizen("b", "Skye", "fac", 50, 1, 2),   // chest holds 2: Aerie eats them, Skye cannot be fed
                citizen("c", "Bolg", "fac", 50, 1, 0));  // needs no food draw — settles on the money Skye never took
        var j = WageDayMath.judge(roster, Map.of("fac", 102.0), Map.of("fac", 2));
        assertEquals(Verdict.SETTLED, j.verdict("a"));
        assertEquals(Verdict.SHORT, j.verdict("b"));
        assertEquals(Verdict.SETTLED, j.verdict("c")); // 51 (Aerie) + 51 (Bolg) = 102 exactly — only possible if Skye's 51 was never touched
        assertEquals(List.of("Skye"), j.unfed("fac"));
        assertFalse(j.coversAll());
    }

    // A money-short citizen is NOT named unfed when food was never
    // the binding constraint — the log names the right shortage.
    @Test void moneyShortCitizenNotNamedUnfed() {
        var roster = List.of(
                citizen("a", "Aerie", "fac", 50, 1, 2),
                citizen("b", "Bolg", "fac", 50, 1, 2));
        var j = WageDayMath.judge(roster, Map.of("fac", 60.0), Map.of("fac", 100));
        assertEquals(Verdict.SETTLED, j.verdict("a"));
        assertEquals(Verdict.SHORT, j.verdict("b"));
        assertTrue(j.unfed("fac").isEmpty());
    }

    // The admin fee is judged INSIDE the precompute: a treasury that
    // covers wages but not wages+fees does not settle the last citizen.
    @Test void adminFeeCountsAgainstTheTreasury() {
        var roster = List.of(
                citizen("a", "Aerie", "fac", 50, 1, 0),
                citizen("b", "Bolg", "fac", 50, 1, 0));
        var shortByFee = WageDayMath.judge(roster, Map.of("fac", 101.0), Map.of("fac", 0));
        assertEquals(Verdict.SETTLED, shortByFee.verdict("a"));
        assertEquals(Verdict.SHORT, shortByFee.verdict("b")); // 51 + 51 = 102 > 101
        var exact = WageDayMath.judge(roster, Map.of("fac", 102.0), Map.of("fac", 0));
        assertTrue(exact.coversAll());
    }

    // Owners are judged independently: one owner's shortfall never
    // touches another owner's roster, treasury or chest.
    @Test void ownersJudgedIndependently() {
        var roster = List.of(
                citizen("a", "Aerie", "fac-a", 50, 1, 2),
                citizen("b", "Bolg", "fac-b", 50, 1, 2));
        var j = WageDayMath.judge(roster, Map.of("fac-a", 0.0, "fac-b", 51.0), Map.of("fac-a", 2, "fac-b", 2));
        assertEquals(Verdict.SHORT, j.verdict("a"));
        assertEquals(Verdict.SETTLED, j.verdict("b"));
    }

    // A missing owner reads as empty pockets and an empty chest.
    @Test void unknownOwnerIsShort() {
        var j = WageDayMath.judge(List.of(citizen("a", "Aerie", "ghost", 10, 1, 1)), Map.of(), Map.of());
        assertEquals(Verdict.SHORT, j.verdict("a"));
        assertEquals(List.of("Aerie"), j.unfed("ghost"));
    }

    // An empty roster covers trivially; an unknown id reads SHORT.
    @Test void emptyRosterAndUnknownIds() {
        var j = WageDayMath.judge(List.of(), Map.of(), Map.of());
        assertTrue(j.coversAll());
        assertEquals(Verdict.SHORT, j.verdict("nobody"));
        assertTrue(j.unfed("fac").isEmpty());
    }
}
