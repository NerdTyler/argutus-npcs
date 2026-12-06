package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*; import java.util.List; import java.util.Set; import java.util.TreeSet;

/**
 * Pre-deploy fix wave (1.5.27) interface-parity pins: the panel
 * paging math every hub now shares (PD-1/PD-3/PD-4 — no silent
 * caps), and the Director plan template set (PD-5 — the hub
 * picker and the /npc director plan add completion read ONE list).
 */
class PreDeployParityTest {
    @Test void pageCountNeverDropsBelowOne(){
        assertEquals(1, GuiSteps.pageCount(0, 45), "an empty list still has exactly one (empty) page");
        assertEquals(1, GuiSteps.pageCount(1, 45));
        assertEquals(1, GuiSteps.pageCount(45, 45), "a full page is one page, not two");
        assertEquals(2, GuiSteps.pageCount(46, 45), "one row over a full page spills to page two");
        assertEquals(2, GuiSteps.pageCount(90, 45));
        assertEquals(3, GuiSteps.pageCount(91, 45));
        assertEquals(1, GuiSteps.pageCount(10, 0), "a degenerate page size degrades to one page, never zero");
    }
    @Test void clampPageKeepsEveryStoredPageReachable(){
        assertEquals(0, GuiSteps.clampPage(0, 100, 45));
        assertEquals(2, GuiSteps.clampPage(2, 100, 45));
        assertEquals(2, GuiSteps.clampPage(99, 100, 45), "a stale page past the end clamps to the last page — rows never vanish");
        assertEquals(0, GuiSteps.clampPage(-3, 100, 45), "negative pages clamp to the first page");
        assertEquals(0, GuiSteps.clampPage(5, 0, 45), "an emptied list falls back to page zero");
    }
    @Test void pageWindowsTileTheWholeList(){
        // For every list size, the union of page windows is the whole list,
        // in order, with no gaps and no repeats — the no-silent-cap property.
        for (int total : new int[]{0, 1, 17, 45, 46, 90, 137}) {
            for (int perPage : new int[]{9, 18, 21, 25, 27, 36, 45}) {
                boolean[] seen = new boolean[total];
                for (int page = 0; page < GuiSteps.pageCount(total, perPage); page++) {
                    int from = GuiSteps.pageStart(page, perPage);
                    int to = GuiSteps.pageEnd(page, perPage, total);
                    assertTrue(from <= to, "window never inverts");
                    for (int idx = from; idx < to; idx++) {
                        assertFalse(seen[idx], "row " + idx + " rendered twice (total " + total + ", perPage " + perPage + ")");
                        seen[idx] = true;
                    }
                }
                for (int idx = 0; idx < total; idx++)
                    assertTrue(seen[idx], "row " + idx + " unreachable (total " + total + ", perPage " + perPage + ")");
            }
        }
    }
    @Test void planTemplatesAreOneCanonicalSet(){
        assertEquals(16, GuiSteps.PLAN_TEMPLATES.size(), "the plan set is the 16 stock templates");
        Set<String> expected = new TreeSet<>(List.of("CITIZEN_HOUSE", "BAKERY", "TACKLE_SHOP", "LUMBER_YARD",
                "SMITHY", "GUARD_POST", "WAREHOUSE", "HOSPITAL", "TAVERN", "MARKET_STALL", "MARKET_HALL", "TOWN_HALL",
                "BARN", "WORKSHOP", "WATCHTOWER", "LIBRARY"));
        assertEquals(expected, new TreeSet<>(GuiSteps.PLAN_TEMPLATES),
                "PD-5: the hub picker and the text completion offer this set — if a template is added, both doors move together");
        for (String t : GuiSteps.PLAN_TEMPLATES)
            assertFalse(BuildMaterials.bill(t, "republic").isEmpty(), "every plan template carries a bill: " + t);
    }
}
