package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.*;

/**
 * §50 hotfix (1.5.35) pins: the Director-materials poster never posts a
 * variant-FAMILY key raw. The live poster (NpcManager.directorSecureHousing)
 * acts on MaterialVariants' PostPlan verbatim, so these pins are the
 * poster's own behaviour, read through its result value.
 */
class MaterialVariantsTest {

    private static Map<String, Integer> byItem(List<MaterialVariants.Line> lines) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var l : lines) out.merge(l.item(), l.qty(), Integer::sum);
        return out;
    }

    // (a) §75 (1.5.38): the house's bed is a REAL bed — the bill's RED_BED
    // is a concrete Material in both target APIs and posts as-is; a bed
    // contract is postable and deliverable. No layout anywhere carries
    // wool bedding any more, so the WOOL family key has no variants left.
    @Test void citizenHouseBedPostsConcreteAsItself() {
        assertTrue(MaterialVariants.isConcrete("RED_BED"));
        assertEquals(List.of(new MaterialVariants.Line("RED_BED", 1)),
                MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "RED_BED", 1).posts());
        assertEquals(Map.of(), MaterialVariants.layoutVariantCounts("CITIZEN_HOUSE", "republic", "WOOL"));
        var plan = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic",
                BuildMaterials.bill("CITIZEN_HOUSE", "republic"));
        assertTrue(plan.resolved());
        assertTrue(plan.severes().isEmpty());
    }

    @Test void hospitalBedPostsConcreteAsItself() {
        // The ward's bill is RED_BED x4 (four real beds) — posts as-is.
        var plan = MaterialVariants.planEntry("HOSPITAL", "republic", "RED_BED", 4);
        assertEquals(Map.of("RED_BED", 4), byItem(plan.posts()));
    }

    @Test void stallWoolIsConcreteOnTheBillItself() {
        // §75: the stall's awning wool is NOT a bed and stays wool — but the
        // bill now carries the concrete split itself (WHITE_WOOL 2 + RED_WOOL 2,
        // its historical delivered split), because the pooled family fallback
        // died with the last wool layout. The raw WOOL key resolves nowhere.
        assertEquals(List.of(new MaterialVariants.Line("WHITE_WOOL", 2)),
                MaterialVariants.planEntry("MARKET_STALL", "republic", "WHITE_WOOL", 2).posts());
        assertEquals(List.of(new MaterialVariants.Line("RED_WOOL", 2)),
                MaterialVariants.planEntry("MARKET_STALL", "republic", "RED_WOOL", 2).posts());
        var dead = MaterialVariants.planEntry("MARKET_STALL", "republic", "WOOL", 4);
        assertFalse(dead.resolved());
        assertTrue(dead.posts().isEmpty());
        assertEquals(1, dead.severes().size());
    }

    @Test void concreteKeysAndPrimaryPostAsThemselves() {
        assertEquals(List.of(new MaterialVariants.Line("GLASS", 4)),
                MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "GLASS", 4).posts());
        assertEquals(List.of(new MaterialVariants.Line("BRICKS", 40)),
                MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "PRIMARY", 40).posts());
        assertTrue(MaterialVariants.isConcrete("GLASS"));
        assertFalse(MaterialVariants.isConcrete("WOOL"));
    }

    // (b) EVERY template's bill, under EVERY government, posts only concrete resolvable item keys.
    @Test void everyTemplateBillPostsOnlyConcreteItems() {
        int checked = 0;
        for (String template : MaterialVariants.ALL_TEMPLATES) {
            for (String gov : MaterialVariants.ALL_GOVERNMENTS) {
                var bill = BuildMaterials.bill(template, gov);
                assertFalse(bill.isEmpty(), template + "/" + gov);
                for (var e : bill.entrySet()) {
                    var plan = MaterialVariants.planEntry(template, gov, e.getKey(), e.getValue());
                    assertTrue(plan.resolved(),
                            () -> template + "/" + gov + " key " + e.getKey() + " unresolved: " + plan.severes());
                    assertEquals(e.getValue(), plan.posts().stream().mapToInt(MaterialVariants.Line::qty).sum(),
                            () -> template + "/" + gov + " key " + e.getKey() + " lost quantity");
                    for (var line : plan.posts()) {
                        assertTrue(MaterialVariants.isConcrete(line.item()),
                                () -> template + "/" + gov + " posted non-concrete " + line.item());
                        assertTrue(MaterialVariants.concreteKeys().contains(line.item()));
                        assertNotEquals("WOOL", line.item());
                    }
                    checked++;
                }
            }
        }
        assertTrue(checked > 500, "audit breadth guard: only " + checked + " bill entries checked");
    }

    @Test void everyLayoutMaterialIsConcreteOrAResolvedVariant() {
        // Layouts are the BuildEngine's posting source (exact items) — every material
        // they name must be concrete in the resolver's table.
        for (String template : MaterialVariants.ALL_TEMPLATES) {
            for (String gov : MaterialVariants.ALL_GOVERNMENTS) {
                for (String entry : Templates.layout(template, gov)) {
                    String mat = entry.substring(entry.lastIndexOf(',') + 1);
                    assertTrue(MaterialVariants.isConcrete(mat),
                            () -> template + "/" + gov + " layout names non-concrete " + mat);
                }
            }
        }
    }

    // (c) An unresolvable key posts NOTHING and yields the SEVERE line naming template + key.
    @Test void unresolvableKeyPostsNothingAndSeveres() {
        // §75: the BED family now RESOLVES — RED_BED is its layout variant
        // (a hypothetical BED bill key posts the real bed). CARPET stays dead.
        assertEquals(List.of(new MaterialVariants.Line("RED_BED", 4)),
                MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "BED", 4).posts());
        var plan = MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "CARPET", 4);
        assertFalse(plan.resolved());
        assertTrue(plan.posts().isEmpty());
        assertEquals(1, plan.severes().size());
        assertTrue(plan.severes().get(0).contains("CITIZEN_HOUSE"), plan.severes().get(0));
        assertTrue(plan.severes().get(0).contains("CARPET"), plan.severes().get(0));
        // §75: WOOL is now unresolvable too — no bill uses it and no layout
        // carries its variants, so the family has nothing to resolve to.
        var wool = MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "WOOL", 6);
        assertFalse(wool.resolved());
        assertTrue(wool.posts().isEmpty());
        assertEquals(1, wool.severes().size());
        // Same verdict through the poster's first-post entry point, and for a nonsense key.
        var viaPoster = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic", Map.of("CARPET", 4));
        assertTrue(viaPoster.posts().isEmpty());
        assertEquals(1, viaPoster.severes().size());
        var nonsense = MaterialVariants.planEntry("BAKERY", "republic", "NOT_A_MATERIAL", 3);
        assertTrue(nonsense.posts().isEmpty());
        assertTrue(nonsense.severes().get(0).contains("BAKERY"));
        assertTrue(nonsense.severes().get(0).contains("NOT_A_MATERIAL"));
    }

    @Test void rewardSplitSumsToTheTotal() {
        var lines = List.of(new MaterialVariants.Line("RED_BED", 1),
                new MaterialVariants.Line("WHITE_WOOL", 2), new MaterialVariants.Line("RED_WOOL", 2));
        var shares = MaterialVariants.splitReward(12.0, lines);
        assertEquals(lines.size(), shares.size());
        assertEquals(12.0, shares.stream().mapToDouble(Double::doubleValue).sum(), 0.0001);
        var capped = MaterialVariants.splitReward(200.0,
                MaterialVariants.planEntry("HOTEL", "republic", "RED_BED", 6).posts());
        assertEquals(200.0, capped.stream().mapToDouble(Double::doubleValue).sum(), 0.0001);
    }

    @Test void emptyShortfallPlansNothing() {
        var plan = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic", Map.of());
        assertTrue(plan.posts().isEmpty());
        assertTrue(plan.severes().isEmpty());
    }
}
