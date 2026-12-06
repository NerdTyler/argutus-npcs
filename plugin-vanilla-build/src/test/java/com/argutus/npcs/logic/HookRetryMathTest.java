package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.HookRetryMath.*;

/** §34 (1.4.2): the hook retry driver's state machine. */
class HookRetryMathTest {

    @Test void connectedIsTerminalAndWins() {
        assertEquals(State.CONNECTED, afterAttempt(true, false, 1, 40));
        // Connected wins even over a simultaneous failure flag and a spent budget.
        assertEquals(State.CONNECTED, afterAttempt(true, true, 40, 40));
        assertTrue(isDone(State.CONNECTED));
    }

    @Test void hardFailureStopsImmediatelyWithBudgetLeft() {
        // A cached genuine failure must never be retried, even on attempt 1 of 40.
        assertEquals(State.FAILED, afterAttempt(false, true, 1, 40));
        assertTrue(isDone(State.FAILED));
        assertFalse(attemptDue(State.FAILED, -1, 10_000, 300));
    }

    @Test void transientStaysPendingUntilBudgetSpent() {
        assertEquals(State.PENDING, afterAttempt(false, false, 1, 40));
        assertEquals(State.PENDING, afterAttempt(false, false, 39, 40));
        assertEquals(State.EXHAUSTED, afterAttempt(false, false, 40, 40));
        assertEquals(State.EXHAUSTED, afterAttempt(false, false, 41, 40));
        assertTrue(isDone(State.EXHAUSTED));
        assertFalse(attemptDue(State.EXHAUSTED, -1, 10_000, 300));
    }

    @Test void budgetIsAtLeastOne() {
        // A misconfigured maxAttempts of 0 must still mean exactly one attempt.
        assertEquals(State.EXHAUSTED, afterAttempt(false, false, 1, 0));
    }

    @Test void firstAttemptIsDueImmediately() {
        assertTrue(attemptDue(State.PENDING, -1, 0, 300));
        assertTrue(attemptDue(State.PENDING, -1, 123_456, 300));
    }

    @Test void intervalGatesLaterAttempts() {
        assertFalse(attemptDue(State.PENDING, 1_000, 1_299, 300));
        assertTrue(attemptDue(State.PENDING, 1_000, 1_300, 300));
        assertTrue(attemptDue(State.PENDING, 1_000, 9_999, 300));
    }

    @Test void terminalStatesAreNeverDue() {
        for (State s : List.of(State.CONNECTED, State.FAILED, State.EXHAUSTED)) {
            assertFalse(attemptDue(s, -1, 0, 300), s.name());
        }
        assertFalse(isDone(State.PENDING));
    }

    @Test void allDoneOnlyWhenEveryHookSettled() {
        assertTrue(allDone(List.of(State.CONNECTED, State.FAILED, State.EXHAUSTED)));
        assertTrue(allDone(List.of()));
        assertFalse(allDone(List.of(State.CONNECTED, State.PENDING)));
        assertFalse(allDone(List.of(State.PENDING)));
    }

    @Test void twoSecondRaceScenarioConnectsOnSecondAttempt() {
        // The 1.4.1 hybrid boot: attempt 1 raced (Factions enabled 2s
        // later), attempt 2 — 15s on — must connect and settle the hook.
        State s = afterAttempt(false, false, 1, 40);
        assertEquals(State.PENDING, s);
        assertTrue(attemptDue(s, 100, 100 + 300, 300));
        assertEquals(State.CONNECTED, afterAttempt(true, false, 2, 40));
    }
}
