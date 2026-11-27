package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
/** v1.1 Generations: children are first heirs in the death waterfall (SPEC §28.1). */
class DeathPurseHeirsTest {
    @Test void childrenTakeRemainderBeforeCrew() {
        var r = DeathPurse.distribute(210, "republic", true, 10, false, 2.0,
                List.of("NPC:child1", "NPC:child2"), List.of("NPC:crew1"), List.of("NPC:cit1"), "PLAYER:owner");
        // funeral 10, remainder 200, estate 20% = 40, rest 160 split between the two children only.
        assertEquals(10, r.funeralBurn(), 0.001);
        assertEquals(40, r.estate(), 0.001);
        assertEquals(2, r.household().size());
        assertEquals(160, r.household().stream().mapToDouble(DeathPurse.Share::amount).sum(), 0.001);
        assertTrue(r.household().stream().allMatch(sh -> sh.recipientKey().startsWith("NPC:child")));
        assertEquals(0, r.burnedRemainder(), 0.001);
    }
    @Test void noChildrenFallsBackToCrewAsBefore() {
        var r = DeathPurse.distribute(210, "republic", true, 10, false, 2.0,
                List.of(), List.of("NPC:crew1"), List.of("NPC:cit1"), "PLAYER:owner");
        assertEquals(1, r.household().size());
        assertEquals("NPC:crew1", r.household().get(0).recipientKey());
    }
    @Test void conservationHoldsWithChildren() {
        var r = DeathPurse.distribute(333.33, "fascist", true, 10, true, 2.0,
                List.of("NPC:kid"), List.of("NPC:crew1"), List.of(), null);
        double total = r.funeralBurn() + r.estate() + r.burnedRemainder()
                + r.household().stream().mapToDouble(DeathPurse.Share::amount).sum();
        assertEquals(333.33, total, 0.02);
    }
}
