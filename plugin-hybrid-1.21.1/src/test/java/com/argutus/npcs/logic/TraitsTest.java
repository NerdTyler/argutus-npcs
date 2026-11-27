package com.argutus.npcs.logic;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class TraitsTest {
    @Test void lookupCaseInsensitive(){ assertEquals(Traits.STRONG, Traits.byName("strong")); }
    @Test void unknownFallsBackNone(){ assertEquals(Traits.NONE, Traits.byName("bogus")); }
    @Test void loyalHasGrace(){ assertEquals(1, Traits.LOYAL.strikeGraceDays); }
    @Test void slyExistsAndIsRateNeutral(){ assertEquals(Traits.SLY, Traits.byName("sly")); assertEquals(1.0, Traits.SLY.rateMult, 0.001); assertEquals(1.0, Traits.SLY.wageMult, 0.001); }
}
