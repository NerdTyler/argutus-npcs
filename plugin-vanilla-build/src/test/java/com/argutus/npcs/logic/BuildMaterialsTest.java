package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class BuildMaterialsTest {
    @Test void primaryMaterialResolvesPerGovernment(){ var b=BuildMaterials.bill("CITIZEN_HOUSE","fascist"); assertEquals(40, b.get("STONE_BRICKS")); assertFalse(b.containsKey("PRIMARY")); }
    @Test void collectiveBuildsInWood(){ var b=BuildMaterials.bill("CITIZEN_HOUSE","collective"); assertEquals(60, b.get("OAK_LOG")); } // 40 primary (oak log) + 20 oak log extras merge
    @Test void houseBillIncludesBedMaterials(){ var b=BuildMaterials.bill("CITIZEN_HOUSE","republic"); assertEquals(1, b.get("RED_BED")); assertFalse(b.containsKey("WOOL")); assertEquals(4, b.get("GLASS")); }
    @Test void signatureBillsAreLandmarks(){ assertTrue(BuildMaterials.totalBlocks(BuildMaterials.bill("TEMPLE","theocracy")) > BuildMaterials.totalBlocks(BuildMaterials.bill("CITIZEN_HOUSE","theocracy"))); }
    @Test void anarchistHasNoSignature(){ assertNull(BuildMaterials.styleFor("anarchist").signatureTemplate()); }
    @Test void shortfallReportsOnlyMissing(){ var bill=BuildMaterials.bill("CITIZEN_HOUSE","republic"); var shortfall=BuildMaterials.shortfall(bill, java.util.Map.of("BRICKS", 40, "OAK_LOG", 20, "GLASS", 4, "RED_BED", 1)); assertTrue(shortfall.isEmpty()); var none=BuildMaterials.shortfall(bill, java.util.Map.of()); assertEquals(bill, none); }
    @Test void stylesCoverAllGovernments(){ for (String g : java.util.List.of("fascist","monarchy","republic","theocracy","oligarchy","warband","collective","junta","anarchist","feudal","technocracy")) assertNotNull(BuildMaterials.styleFor(g).layout()); }
}
