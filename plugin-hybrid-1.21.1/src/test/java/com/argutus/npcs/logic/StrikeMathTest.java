package com.argutus.npcs.logic;
import com.argutus.npcs.model.NpcState;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class StrikeMathTest {
    @Test void paidIsActive(){ assertEquals(NpcState.ACTIVE, StrikeMath.stateForUnpaidDays(0,1,2,3,Traits.NONE)); }
    @Test void oneDayWarns(){ assertEquals(NpcState.UNPAID_WARNING, StrikeMath.stateForUnpaidDays(1,1,2,3,Traits.NONE)); }
    @Test void twoDaysStrike(){ assertEquals(NpcState.ON_STRIKE, StrikeMath.stateForUnpaidDays(2,1,2,3,Traits.NONE)); }
    @Test void threeDaysQuit(){ assertEquals(NpcState.QUIT, StrikeMath.stateForUnpaidDays(3,1,2,3,Traits.NONE)); }
    @Test void loyalGraceDelays(){ assertEquals(NpcState.ON_STRIKE, StrikeMath.stateForUnpaidDays(3,1,2,3,Traits.LOYAL)); }
    @Test void strikersDontWork(){ assertFalse(StrikeMath.willWork(NpcState.ON_STRIKE)); assertTrue(StrikeMath.willWork(NpcState.UNPAID_WARNING)); }
}
