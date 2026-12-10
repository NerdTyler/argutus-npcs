package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import com.argutus.npcs.logic.NpcCompanyDirector.*; import java.util.List;
class NpcCompanyDirectorTest {
    private Snapshot base(){ return new Snapshot(1000, 100, 200, 0, 3, 4, 6, false, false, false, 7, 14); }
    @Test void healthyCompanyPaysWagesFirst(){ var a=NpcCompanyDirector.decide(base()); assertEquals(Action.PAY_WAGES, a.get(0)); assertFalse(a.contains(Action.ENTER_DEBT)); }
    @Test void brokeCompanyEntersDebt(){ var s=new Snapshot(50, 100, 200, 0, 3, 4, 6, false, false, false, 7, 14); assertEquals(List.of(Action.ENTER_DEBT), NpcCompanyDirector.decide(s)); }
    @Test void sustainedInsolvencyWindsDown(){ var s=new Snapshot(500, 100, 600, 6, 3, 4, 6, false, false, false, 7, 14); assertEquals(List.of(Action.ENTER_DEBT, Action.WIND_DOWN), NpcCompanyDirector.decide(s)); }
    // §18.4 (1.5.50): a rival player company is not an input to the verdict —
    // a healthy NPC company keeps operating; nothing winds it down but insolvency.
    @Test void rivalPlayerCompanyDoesNotWindDown(){ var a=NpcCompanyDirector.decide(base()); assertFalse(a.contains(Action.WIND_DOWN)); assertFalse(a.contains(Action.ENTER_DEBT)); assertEquals(Action.PAY_WAGES, a.get(0)); }
    // §18.4 (1.5.50): contracts are contestable immediately — no window to wait out.
    @Test void contractAcceptableImmediately(){ var s=new Snapshot(1000, 100, 200, 0, 3, 4, 6, false, true, false, 7, 14); var a=NpcCompanyDirector.decide(s); assertTrue(a.contains(Action.ACCEPT_CONTRACT)); assertTrue(a.contains(Action.DELIVER)); assertFalse(NpcCompanyDirector.decide(base()).contains(Action.ACCEPT_CONTRACT)); }
    @Test void lowInputsPostBuyContract(){ var s=new Snapshot(1000, 100, 200, 0, 3, 4, 6, true, false, false, 7, 14); assertTrue(NpcCompanyDirector.decide(s).contains(Action.POST_BUY_CONTRACT)); }
    @Test void hiringNeedsReserveAndExpansionNeedsMore(){ var rich=new Snapshot(5000, 100, 200, 0, 3, 4, 6, false, false, true, 7, 14); var a=NpcCompanyDirector.decide(rich); assertTrue(a.contains(Action.HIRE)); assertTrue(a.contains(Action.EXPAND)); var thin=new Snapshot(300, 100, 200, 0, 3, 4, 6, false, false, true, 7, 14); var b=NpcCompanyDirector.decide(thin); assertFalse(b.contains(Action.HIRE)); assertFalse(b.contains(Action.EXPAND)); }
    @Test void overCapFires(){ var s=new Snapshot(1000, 100, 200, 0, 3, 8, 6, false, false, false, 7, 14); assertTrue(NpcCompanyDirector.decide(s).contains(Action.FIRE)); }
    // §18.4 (1.5.50) re-charter: only rival-killed books come back.
    @Test void recharterOnlyForRivalKilledBooks(){ assertTrue(NpcCompanyDirector.recharterEligible("WOUND_DOWN", true)); assertFalse(NpcCompanyDirector.recharterEligible("WOUND_DOWN", false)); assertFalse(NpcCompanyDirector.recharterEligible("ACTIVE", true)); assertFalse(NpcCompanyDirector.recharterEligible("GONE", true)); assertFalse(NpcCompanyDirector.recharterEligible("PENDING", true)); }
}
