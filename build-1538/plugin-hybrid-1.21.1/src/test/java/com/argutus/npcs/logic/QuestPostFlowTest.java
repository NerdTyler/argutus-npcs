package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** §M/IA-2 (1.5.36, N-1) pins: the posting flow's gate conjunction (directorCanSpend + module caps BEFORE escrow) and the register-refusal unwind. */
class QuestPostFlowTest {

    @Test void allGatesMustHoldBeforeWithdrawal() {
        assertTrue(QuestPostFlow.mayWithdraw(true, false, true, true));
        assertFalse(QuestPostFlow.mayWithdraw(false, false, true, true)); // feature off
        assertFalse(QuestPostFlow.mayWithdraw(true, true, true, true));   // runway suspension
        assertFalse(QuestPostFlow.mayWithdraw(true, false, false, true)); // directorCanSpend / reserve floor refuses
        assertFalse(QuestPostFlow.mayWithdraw(true, false, true, false)); // module caps refuse
    }

    @Test void manualFlowBindsModuleCapsAndTreasuryOnly() {
        assertTrue(QuestPostFlow.mayWithdrawManual(true, true, true));
        assertFalse(QuestPostFlow.mayWithdrawManual(true, false, true));
        assertFalse(QuestPostFlow.mayWithdrawManual(true, true, false));
        assertFalse(QuestPostFlow.mayWithdrawManual(false, true, true));
    }

    @Test void registerRefusalCancelsAndRefunds() {
        assertEquals(QuestPostFlow.OnRegister.KEEP, QuestPostFlow.onRegister(true, true));
        assertEquals(QuestPostFlow.OnRegister.CANCEL_AND_REFUND, QuestPostFlow.onRegister(false, true));
        assertEquals(QuestPostFlow.OnRegister.REFUND_ONLY, QuestPostFlow.onRegister(false, false));
    }

    @Test void rewardMustBePositive() {
        assertTrue(QuestPostFlow.rewardPostable(100));
        assertFalse(QuestPostFlow.rewardPostable(0));
        assertFalse(QuestPostFlow.rewardPostable(-5));
        assertFalse(QuestPostFlow.rewardPostable(Double.NaN));
    }
}
