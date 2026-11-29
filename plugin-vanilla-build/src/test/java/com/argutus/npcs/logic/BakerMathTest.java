package com.argutus.npcs.logic;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static com.argutus.npcs.logic.BakerMath.*;

/**
 * §40 (NPCs 1.5.5, Tyler orders 2026-11-28 "add a baker so a town
 * can be completely self sustaining — and faction" + "have him have
 * the option of finding the wheat automatically"): the baker. The
 * inviolable rules under test: bread out NEVER exceeds wheat in / 3
 * (the true vanilla crafting ratio — conversion, not creation), the
 * away-work cap with its rounding pinned, the auto-find search plan
 * (ON = the whole town storage in order; OFF = his assigned chest
 * with the material fallback), and the role's place in the §37
 * eligibility matrix (CONVERSION kind, same gates as production).
 */
class BakerMathTest {

    // ------------------------------------------------------------ the 3:1 honesty rule

    @Test
    void breadIsFloorOfWheatOverThree() {
        assertEquals(0, breadFromWheat(0));
        assertEquals(0, breadFromWheat(1));
        assertEquals(0, breadFromWheat(2));
        assertEquals(1, breadFromWheat(3));
        assertEquals(1, breadFromWheat(4));
        assertEquals(2, breadFromWheat(7));
        assertEquals(21, breadFromWheat(64));
        assertEquals(0, breadFromWheat(-9));
    }

    @Test
    void conversionsNeverExceedTheWheat() {
        // The cap and the chest's room can only ever REDUCE the bake.
        assertEquals(2, conversions(7, 16, 64));   // wheat binds
        assertEquals(1, conversions(30, 1, 64));   // cap binds
        assertEquals(1, conversions(30, 16, 1));   // chest room binds
        assertEquals(0, conversions(30, 16, 0));   // full chest: bake nothing
        assertEquals(0, conversions(2, 16, 64));   // not even one loaf in the wheat
        assertEquals(0, conversions(30, 0, 64));   // cap 0 disables
        assertEquals(0, conversions(-3, 16, 64));
        for (int wheat = 0; wheat <= 99; wheat++) {
            int bread = conversions(wheat, 16, 64);
            assertTrue(bread * WHEAT_PER_BREAD <= Math.max(0, wheat), "bread conjured from wheat=" + wheat);
        }
    }

    // ------------------------------------------------------------ the daily cap

    @Test
    void dailyCapRoundingIsPinned() {
        assertEquals(8, dailyCap(16, 0.5, 1.0));        // the default shape: 16 x 0.5 x 1.0
        assertEquals(8, dailyCap(16, 0.5, 1.025));      // 8.2 rounds down — level 1's live mult
        assertEquals(20, dailyCap(16, 1.0, 1.25));      // perk-cap level mult
        assertEquals(1, dailyCap(1, 0.5, 1.0));         // 0.5 rounds half-up to 1 (the §37 pin)
        assertEquals(0, dailyCap(16, 0.0, 1.25));       // zero efficiency, zero bake
        assertEquals(0, dailyCap(0, 0.5, 1.0));         // base 0 disables the simulated bake
        assertEquals(0, dailyCap(-4, 0.5, 1.0));
        assertEquals(16, dailyCap(16, 1.7, 1.0));       // efficiency clamps to 1
        assertEquals(0, dailyCap(16, 0.5, -1.0));       // multipliers floor at 0
    }

    // ------------------------------------------------------------ the auto-find plan

    @Test
    void autoFindOnSearchesTheWholeTownStorageInOrder() {
        assertEquals(List.of(Slot.PERSONAL, Slot.MATERIAL, Slot.FOOD, Slot.TOWN_MATERIAL, Slot.TOWN_FOOD),
                searchOrder(true));
    }

    @Test
    void autoFindOffIsHisChestOnlyWithTheMaterialFallback() {
        // OFF restricts the source to his assigned chest; MATERIAL_FALLBACK is
        // the documented tail — consulted only when no personal chest resolves.
        assertEquals(List.of(Slot.PERSONAL, Slot.MATERIAL_FALLBACK), searchOrder(false));
    }

    // ------------------------------------------------------------ §37 eligibility for the role

    @Test
    void bakerIsAConversionKind() {
        assertEquals(AwayWorkMath.SimKind.CONVERSION, AwayWorkMath.kindForRole("BAKER"));
        assertEquals(AwayWorkMath.SimKind.PRODUCTION, AwayWorkMath.kindForRole("FARMER"));
        assertEquals(AwayWorkMath.SimKind.NONE, AwayWorkMath.kindForRole("RESIDENT"));
    }

    @Test
    void bakerPassesTheSameEligibilityMatrix() {
        // An eligible baker: everything on, active, faction-owned, unwatched.
        assertEquals(AwayWorkMath.Exclusion.NONE,
                AwayWorkMath.exclusion(true, true, true, "ACTIVE", "BAKER", "FACTION", false, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.NONE,
                AwayWorkMath.exclusion(true, true, true, "UNPAID_WARNING", "BAKER", "PLAYER", false, false, false, false));
        // …and every gate that stops a farmer stops a baker.
        assertEquals(AwayWorkMath.Exclusion.LIVE_WORKED,
                AwayWorkMath.exclusion(true, true, true, "ACTIVE", "BAKER", "FACTION", true, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.DEAD_OR_GONE,
                AwayWorkMath.exclusion(true, true, true, "DEAD", "BAKER", "FACTION", false, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.PRISONER,
                AwayWorkMath.exclusion(true, true, true, "PRISONER", "BAKER", "FACTION", false, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.MASTER_OFF,
                AwayWorkMath.exclusion(false, true, true, "ACTIVE", "BAKER", "FACTION", false, false, false, false));
        assertEquals(AwayWorkMath.Exclusion.NOT_WORKING,
                AwayWorkMath.exclusion(true, true, true, "ON_STRIKE", "BAKER", "FACTION", false, false, false, false));
    }

    // ------------------------------------------------------------ the record toggle

    @Test
    void autoFindDefaultsOnAndRoundTrips() {
        var r = new com.argutus.npcs.model.NpcRecord(UUID.randomUUID(),
                com.argutus.npcs.model.NpcKind.WORKER, com.argutus.npcs.model.NpcRole.BAKER,
                com.argutus.npcs.model.OwnerType.PLAYER, UUID.randomUUID().toString(), "Testbaker");
        assertTrue(r.bakerAutoFind(), "a fresh baker auto-finds by default");
        r.setBakerAutoFind(false);
        Map<String, Object> m = r.toMap();
        assertEquals(Boolean.FALSE, m.get("baker-auto-find"));
        assertFalse(com.argutus.npcs.model.NpcRecord.fromMap(m).bakerAutoFind());
        // A pre-1.5.5 record has no key at all — it must load as ON, not OFF.
        m.remove("baker-auto-find");
        assertTrue(com.argutus.npcs.model.NpcRecord.fromMap(m).bakerAutoFind());
    }
}
