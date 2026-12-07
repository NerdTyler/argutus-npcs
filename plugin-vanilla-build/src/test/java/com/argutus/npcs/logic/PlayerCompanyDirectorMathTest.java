package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
class PlayerCompanyDirectorMathTest {
    // A healthy company: 3 employees costing 30/day, 1000 in hand, pool waiting, stores full, no contract.
    private PlayerCompanyDirectorMath.Snapshot snap(double treasury, double rosterCost, double candidateCost, int employees, int pool, boolean inputsLow, boolean deliverable) {
        return new PlayerCompanyDirectorMath.Snapshot(treasury, rosterCost, candidateCost, employees, 10, pool, 7, inputsLow, deliverable);
    }
    @Test void hiresWhenReserveCoversTheWouldBeRoster(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(1000, 30, 12, 3, 2, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); }
    @Test void noHireWhenReserveMissesByTheCandidate(){ assertFalse(PlayerCompanyDirectorMath.decide(snap(293, 30, 12, 3, 2, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); } // (30+12)*7 = 294
    @Test void noHireAtCap(){ assertFalse(PlayerCompanyDirectorMath.decide(snap(100000, 30, 12, 10, 2, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); }
    @Test void noHireFromEmptyPool(){ assertFalse(PlayerCompanyDirectorMath.decide(snap(1000, 30, 0, 3, 0, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); }
    @Test void firstHireNeedsTheCandidatesOwnReserve(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(84, 0, 12, 0, 1, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); assertFalse(PlayerCompanyDirectorMath.decide(snap(83, 0, 12, 0, 1, false, false)).contains(PlayerCompanyDirectorMath.Action.HIRE)); }
    @Test void shedsWhenTreasuryFallsBelowTheReserve(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(209, 30, 12, 3, 2, false, false)).contains(PlayerCompanyDirectorMath.Action.SHED)); } // 30*7 = 210
    @Test void noShedAtExactlyTheReserve(){ assertFalse(PlayerCompanyDirectorMath.decide(snap(210, 30, 12, 3, 2, false, false)).contains(PlayerCompanyDirectorMath.Action.SHED)); }
    @Test void shedsWhenOverCapEvenIfRich(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(100000, 30, 12, 11, 0, false, false)).contains(PlayerCompanyDirectorMath.Action.SHED)); }
    @Test void shedAndHireNeverTogether(){ var a = PlayerCompanyDirectorMath.decide(snap(100, 30, 12, 3, 2, false, false)); assertTrue(a.contains(PlayerCompanyDirectorMath.Action.SHED)); assertFalse(a.contains(PlayerCompanyDirectorMath.Action.HIRE)); }
    @Test void shedNeededVerdicts(){ assertTrue(PlayerCompanyDirectorMath.shedNeeded(100, 30, 3, 7)); assertFalse(PlayerCompanyDirectorMath.shedNeeded(210, 30, 3, 7)); assertFalse(PlayerCompanyDirectorMath.shedNeeded(0, 30, 0, 7)); assertFalse(PlayerCompanyDirectorMath.shedNeeded(0, 0, 3, 7)); }
    @Test void postsBuyContractWhenInputsLow(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(1000, 30, 12, 3, 0, true, false)).contains(PlayerCompanyDirectorMath.Action.POST_BUY_CONTRACT)); }
    @Test void deliversWhenReady(){ assertTrue(PlayerCompanyDirectorMath.decide(snap(1000, 30, 12, 3, 0, false, true)).contains(PlayerCompanyDirectorMath.Action.DELIVER)); }
    @Test void quietDayDecidesNothing(){ assertEquals(List.of(), PlayerCompanyDirectorMath.decide(snap(1000, 30, 12, 3, 0, false, false))); }
    @Test void shedComesFirst(){ var a = PlayerCompanyDirectorMath.decide(snap(100, 30, 12, 3, 0, true, true)); assertEquals(PlayerCompanyDirectorMath.Action.SHED, a.get(0)); }
    // §84 (1.5.46): the effective cap — an exempt CEO's company is
    // judged against no cap at all; everyone else keeps theirs.
    @Test void effectiveCapExemptIsUnbounded(){ assertEquals(Integer.MAX_VALUE, PlayerCompanyDirectorMath.effectiveCap(10, true)); }
    @Test void effectiveCapNonExemptUnchanged(){ assertEquals(10, PlayerCompanyDirectorMath.effectiveCap(10, false)); }
    @Test void exemptDirectorHiresPastTheConfiguredCap(){
        var s = new PlayerCompanyDirectorMath.Snapshot(100000, 30, 12, 15, PlayerCompanyDirectorMath.effectiveCap(10, true), 2, 7, false, false);
        assertTrue(PlayerCompanyDirectorMath.decide(s).contains(PlayerCompanyDirectorMath.Action.HIRE));
        assertFalse(PlayerCompanyDirectorMath.decide(s).contains(PlayerCompanyDirectorMath.Action.SHED));
    }
    @Test void nonExemptDirectorAtCapStillBlocked(){
        var s = new PlayerCompanyDirectorMath.Snapshot(100000, 30, 12, 10, PlayerCompanyDirectorMath.effectiveCap(10, false), 2, 7, false, false);
        assertFalse(PlayerCompanyDirectorMath.decide(s).contains(PlayerCompanyDirectorMath.Action.HIRE));
    }
}
