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

    // (a) CITIZEN_HOUSE wool posts WHITE_WOOL + RED_WOOL with plan counts and NO WOOL contract.
    @Test void citizenHouseWoolPostsConcreteVariantsWithPlanCounts() {
        // The build plan itself: the house layout places one WHITE_WOOL and one RED_WOOL.
        assertEquals(Map.of("WHITE_WOOL", 1, "RED_WOOL", 1),
                MaterialVariants.layoutVariantCounts("CITIZEN_HOUSE", "republic", "WOOL"));
        // The bill asks WOOL x6; the poster splits it across the plan's variants in plan proportion (1:1).
        var plan = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic", Map.of("WOOL", 6));
        assertTrue(plan.resolved());
        assertTrue(plan.severes().isEmpty());
        assertEquals(Map.of("WHITE_WOOL", 3, "RED_WOOL", 3), byItem(plan.posts()));
        assertFalse(byItem(plan.posts()).containsKey("WOOL"));
        assertEquals(6, plan.posts().stream().mapToInt(MaterialVariants.Line::qty).sum());
    }

    @Test void hospitalWoolSplitMatchesItsLayoutExactly() {
        // The ward layout places 4 WHITE_WOOL + 4 RED_WOOL and the bill is WOOL x8 — the split IS the layout.
        var plan = MaterialVariants.planEntry("HOSPITAL", "republic", "WOOL", 8);
        assertEquals(Map.of("WHITE_WOOL", 4, "RED_WOOL", 4), byItem(plan.posts()));
    }

    @Test void stallWoolFallsBackToPooledLayoutVariants() {
        // MARKET_STALL's own layout places no wool (canopy is bill-only); the pooled
        // layout family is still WHITE/RED in equal measure — no per-template case.
        var plan = MaterialVariants.planEntry("MARKET_STALL", "republic", "WOOL", 4);
        assertTrue(plan.resolved());
        assertEquals(Map.of("WHITE_WOOL", 2, "RED_WOOL", 2), byItem(plan.posts()));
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
        var plan = MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "BED", 4);
        assertFalse(plan.resolved());
        assertTrue(plan.posts().isEmpty());
        assertEquals(1, plan.severes().size());
        assertTrue(plan.severes().get(0).contains("CITIZEN_HOUSE"), plan.severes().get(0));
        assertTrue(plan.severes().get(0).contains("BED"), plan.severes().get(0));
        // Same verdict through the poster's first-post entry point, and for a nonsense key.
        var viaPoster = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic", Map.of("BED", 4));
        assertTrue(viaPoster.posts().isEmpty());
        assertEquals(1, viaPoster.severes().size());
        var nonsense = MaterialVariants.planEntry("BAKERY", "republic", "NOT_A_MATERIAL", 3);
        assertTrue(nonsense.posts().isEmpty());
        assertTrue(nonsense.severes().get(0).contains("BAKERY"));
        assertTrue(nonsense.severes().get(0).contains("NOT_A_MATERIAL"));
    }

    @Test void rewardSplitSumsToTheTotal() {
        var lines = MaterialVariants.planEntry("CITIZEN_HOUSE", "republic", "WOOL", 6).posts();
        var shares = MaterialVariants.splitReward(12.0, lines);
        assertEquals(lines.size(), shares.size());
        assertEquals(12.0, shares.stream().mapToDouble(Double::doubleValue).sum(), 0.0001);
        var capped = MaterialVariants.splitReward(200.0,
                MaterialVariants.planEntry("HOTEL", "republic", "WOOL", 16).posts());
        assertEquals(200.0, capped.stream().mapToDouble(Double::doubleValue).sum(), 0.0001);
    }

    @Test void emptyShortfallPlansNothing() {
        var plan = MaterialVariants.planFirstPost("CITIZEN_HOUSE", "republic", Map.of());
        assertTrue(plan.posts().isEmpty());
        assertTrue(plan.severes().isEmpty());
    }
}
