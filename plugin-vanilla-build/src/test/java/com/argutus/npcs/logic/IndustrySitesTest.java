package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §80 (1.5.39): the industry sites - one template per TownPlanner
 * industry, the corporate office, the output gate math, and the
 * layout invariants the build engine relies on (no cell twice: the
 * §70 construction bill is derived from the layout verbatim).
 */
class IndustrySitesTest {

    private static final List<String> SITES = List.of(
            "FACTORY_FARM", "MINE_WORKS", "CANNERY", "SAWMILL", "MATERIALS_YARD", "GAME_HALL");

    @Test
    void everyPlannerIndustryHasASite() {
        assertEquals("FACTORY_FARM", TownPlanner.siteTemplateFor("farmer"));
        assertEquals("MINE_WORKS", TownPlanner.siteTemplateFor("miner"));
        assertEquals("CANNERY", TownPlanner.siteTemplateFor("fisher"));
        assertEquals("SAWMILL", TownPlanner.siteTemplateFor("woodcutter"));
        assertEquals("MATERIALS_YARD", TownPlanner.siteTemplateFor("digger"));
        assertEquals("GAME_HALL", TownPlanner.siteTemplateFor("hunter"));
    }

    @Test
    void sitelessIndustriesReadNull() {
        assertNull(TownPlanner.siteTemplateFor("bakery"));
        assertNull(TownPlanner.siteTemplateFor("banking"));
        assertNull(TownPlanner.siteTemplateFor("security"));
        assertNull(TownPlanner.siteTemplateFor(null));
        assertNull(TownPlanner.siteTemplateFor("nonsense"));
    }

    @Test
    void siteLayoutsAreSubstantialAndCellUnique() {
        for (String t : SITES) {
            List<String> layout = Templates.layout(t, "republic");
            assertTrue(layout.size() > 80, t + " layout too small: " + layout.size());
            Set<String> cells = new HashSet<>();
            for (String e : layout) {
                String cell = e.substring(0, e.lastIndexOf(','));
                assertTrue(cells.add(cell), t + " places " + cell + " twice");
            }
        }
        List<String> office = Templates.layout("CORPORATE_OFFICE", "republic");
        assertTrue(office.size() > 150, "office layout too small: " + office.size());
        Set<String> cells = new HashSet<>();
        for (String e : office) {
            String cell = e.substring(0, e.lastIndexOf(','));
            assertTrue(cells.add(cell), "CORPORATE_OFFICE places " + cell + " twice");
        }
    }

    @Test
    void sitesReadAsTheirTrade() {
        assertTrue(Templates.layout("FACTORY_FARM", "republic").stream().anyMatch(e -> e.endsWith(",WHEAT")));
        assertTrue(Templates.layout("FACTORY_FARM", "republic").stream().anyMatch(e -> e.endsWith(",OAK_FENCE")));
        assertTrue(Templates.layout("FACTORY_FARM", "republic").stream().anyMatch(e -> e.endsWith(",HAY_BLOCK")));
        assertTrue(Templates.layout("MINE_WORKS", "republic").stream().anyMatch(e -> e.endsWith(",IRON_BLOCK")));
        assertTrue(Templates.layout("MINE_WORKS", "republic").stream().anyMatch(e -> e.endsWith(",RAIL")));
        assertTrue(Templates.layout("CANNERY", "republic").stream().anyMatch(e -> e.endsWith(",BARREL")));
        assertTrue(Templates.layout("SAWMILL", "republic").stream().anyMatch(e -> e.endsWith(",STONECUTTER")));
        assertTrue(Templates.layout("MATERIALS_YARD", "republic").stream().anyMatch(e -> e.endsWith(",CHEST")));
        assertTrue(Templates.layout("GAME_HALL", "republic").stream().anyMatch(e -> e.endsWith(",CAMPFIRE")));
        assertTrue(Templates.layout("CORPORATE_OFFICE", "republic").stream().anyMatch(e -> e.endsWith(",LECTERN")));
    }

    @Test
    void sitesBillRealMaterialsUnderEveryGovernment() {
        for (String t : SITES) {
            for (String gov : MaterialVariants.ALL_GOVERNMENTS) {
                assertTrue(BuildMaterials.totalBlocks(BuildMaterials.bill(t, gov)) > 50,
                        t + " under " + gov + " bills too little");
            }
        }
        assertTrue(BuildMaterials.totalBlocks(BuildMaterials.bill("CORPORATE_OFFICE", "fascist")) > 150);
        assertTrue(MaterialVariants.ALL_TEMPLATES.containsAll(SITES));
        assertTrue(MaterialVariants.ALL_TEMPLATES.contains("CORPORATE_OFFICE"));
    }

    @Test
    void siteFactorIsTheConfiguredPercentage() {
        assertEquals(1.0, IndustryMath.siteFactor(true, 100, 50), 1e-9);
        assertEquals(0.5, IndustryMath.siteFactor(false, 100, 50), 1e-9);
        assertEquals(0.75, IndustryMath.siteFactor(true, 75, 50), 1e-9);
        assertEquals(0.0, IndustryMath.siteFactor(false, 100, 0), 1e-9);
        assertEquals(2.0, IndustryMath.siteFactor(true, 500, 50), 1e-9); // clamped at 200%
    }

    @Test
    void gatedYieldFloorsAndNeverInvents() {
        assertEquals(10, IndustryMath.gatedYield(10, 1.0));
        assertEquals(5, IndustryMath.gatedYield(10, 0.5));
        assertEquals(4, IndustryMath.gatedYield(9, 0.5)); // floor(4.5)
        assertEquals(0, IndustryMath.gatedYield(10, 0.0));
        assertEquals(0, IndustryMath.gatedYield(0, 0.5));
        assertEquals(0, IndustryMath.gatedYield(-3, 0.5));
    }
}
