package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.npcs.logic.NpcCompanyDirector.*; import java.util.List;
class NpcCompanyDirectorTest {
    private Snapshot base(){ return new Snapshot(1000, 100, 200, 0, 3, 4, 6, false, false, false, false, 7, 14, false); }
    @Test void healthyCompanyPaysWagesFirst(){ var a=NpcCompanyDirector.decide(base()); assertEquals(Action.PAY_WAGES, a.get(0)); assertFalse(a.contains(Action.ENTER_DEBT)); }
    @Test void brokeCompanyEntersDebt(){ var s=new Snapshot(50, 100, 200, 0, 3, 4, 6, false, false, false, false, 7, 14, false); assertEquals(List.of(Action.ENTER_DEBT), NpcCompanyDirector.decide(s)); }
    @Test void sustainedInsolvencyWindsDown(){ var s=new Snapshot(500, 100, 600, 6, 3, 4, 6, false, false, false, false, 7, 14, false); assertEquals(List.of(Action.ENTER_DEBT, Action.WIND_DOWN), NpcCompanyDirector.decide(s)); }
    @Test void rivalPlayerCompanyWindsDownImmediately(){ var s=new Snapshot(1000, 100, 200, 0, 3, 4, 6, false, false, false, false, 7, 14, true); assertEquals(List.of(Action.WIND_DOWN), NpcCompanyDirector.decide(s)); }
    @Test void contractsOnlyFromExpiredPlayerFirstPool(){ var s=new Snapshot(1000, 100, 200, 0, 3, 4, 6, false, false, true, false, 7, 14, false); assertTrue(NpcCompanyDirector.decide(s).contains(Action.ACCEPT_CONTRACT)); assertFalse(NpcCompanyDirector.decide(base()).contains(Action.ACCEPT_CONTRACT)); }
    @Test void lowInputsPostBuyContractAndReadyGoodsDeliver(){ var s=new Snapshot(1000, 100, 200, 0, 3, 4, 6, true, true, false, false, 7, 14, false); var a=NpcCompanyDirector.decide(s); assertTrue(a.contains(Action.POST_BUY_CONTRACT)); assertTrue(a.contains(Action.DELIVER)); }
    @Test void hiringNeedsReserveAndExpansionNeedsMore(){ var rich=new Snapshot(5000, 100, 200, 0, 3, 4, 6, false, false, false, true, 7, 14, false); var a=NpcCompanyDirector.decide(rich); assertTrue(a.contains(Action.HIRE)); assertTrue(a.contains(Action.EXPAND)); var thin=new Snapshot(300, 100, 200, 0, 3, 4, 6, false, false, false, true, 7, 14, false); var b=NpcCompanyDirector.decide(thin); assertFalse(b.contains(Action.HIRE)); assertFalse(b.contains(Action.EXPAND)); }
    @Test void overCapFires(){ var s=new Snapshot(1000, 100, 200, 0, 3, 8, 6, false, false, false, false, 7, 14, false); assertTrue(NpcCompanyDirector.decide(s).contains(Action.FIRE)); }
}
